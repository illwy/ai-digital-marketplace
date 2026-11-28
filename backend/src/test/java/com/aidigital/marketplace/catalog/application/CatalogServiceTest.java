package com.aidigital.marketplace.catalog.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Set;

import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;

import com.aidigital.marketplace.catalog.api.dto.ProductView;
import com.aidigital.marketplace.catalog.api.dto.ProductWriteRequest;
import com.aidigital.marketplace.catalog.infrastructure.entity.CategoryEntity;
import com.aidigital.marketplace.catalog.infrastructure.entity.ProductEntity;
import com.aidigital.marketplace.catalog.infrastructure.mapper.CategoryMapper;
import com.aidigital.marketplace.catalog.infrastructure.mapper.ProductMapper;
import com.aidigital.marketplace.inventory.application.InventoryService;
import com.aidigital.marketplace.node.application.NodePlanService;
import com.aidigital.marketplace.shared.web.ApiException;
import com.aidigital.marketplace.shared.web.ListResponse;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;

@ExtendWith(MockitoExtension.class)
class CatalogServiceTest {

    @BeforeAll
    static void initMybatisPlusLambdaCache() {
        MybatisConfiguration configuration = new MybatisConfiguration();
        configuration.setMapUnderscoreToCamelCase(true);
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(configuration, "");
        TableInfoHelper.initTableInfo(assistant, CategoryEntity.class);
        TableInfoHelper.initTableInfo(assistant, ProductEntity.class);
    }

    @Mock
    private CategoryMapper categoryMapper;

    @Mock
    private ProductMapper productMapper;

    @Mock
    private InventoryService inventoryService;

    @Mock
    private NodePlanService nodePlanService;

    private CatalogService catalogService;

    @BeforeEach
    void setUp() {
        catalogService = new CatalogService(categoryMapper, productMapper, inventoryService, nodePlanService);
    }

    @Test
    void deleteCategoryRejectsCategoryInUse() {
        when(categoryMapper.selectById(3L)).thenReturn(category(3L));
        when(productMapper.selectCount(any())).thenReturn(2L);

        assertThatThrownBy(() -> catalogService.deleteCategory(3L))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException api = (ApiException) ex;
                    assertThat(api.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(api.getCode()).isEqualTo("CATEGORY_IN_USE");
                });
        verify(categoryMapper, never()).deleteById(any(java.io.Serializable.class));
    }

    @Test
    void deleteCategoryDeletesUnusedCategory() {
        when(categoryMapper.selectById(3L)).thenReturn(category(3L));
        when(productMapper.selectCount(any())).thenReturn(0L);

        catalogService.deleteCategory(3L);

        verify(categoryMapper).deleteById(3L);
    }

    @Test
    void getOnSaleRejectsOffSaleProduct() {
        when(productMapper.selectById(7L)).thenReturn(product(7L, "ACCOUNT", "OFF_SALE"));

        assertThatThrownBy(() -> catalogService.getOnSale(7L))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException api = (ApiException) ex;
                    assertThat(api.getStatus()).isEqualTo(HttpStatus.NOT_FOUND);
                    assertThat(api.getCode()).isEqualTo("PRODUCT_NOT_FOUND");
                });
    }

    @Test
    void requireOnSaleRejectsOffSaleProductWithConflict() {
        when(productMapper.selectById(7L)).thenReturn(product(7L, "ACCOUNT", "OFF_SALE"));

        assertThatThrownBy(() -> catalogService.requireOnSale(7L))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException api = (ApiException) ex;
                    assertThat(api.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(api.getCode()).isEqualTo("PRODUCT_NOT_ON_SALE");
                });
    }

    @Test
    void requireAnyReturnsOffSaleProductForPaidWorkers() {
        ProductEntity offSale = product(7L, "NODE_SUBSCRIPTION", "OFF_SALE");
        when(productMapper.selectById(7L)).thenReturn(offSale);

        assertThat(catalogService.requireAny(7L)).isSameAs(offSale);
    }

    @Test
    void createProductRequiresExistingCategory() {
        when(categoryMapper.selectById(99L)).thenReturn(null);

        assertThatThrownBy(() -> catalogService.createProduct(new ProductWriteRequest(
                99L, "商品", "desc", null, 1000, "ACCOUNT", "DRAFT")))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException api = (ApiException) ex;
                    assertThat(api.getStatus()).isEqualTo(HttpStatus.NOT_FOUND);
                    assertThat(api.getCode()).isEqualTo("CATEGORY_NOT_FOUND");
                });
        verify(productMapper, never()).insert(any(ProductEntity.class));
    }

    @Test
    void nodeSubscriptionProductShowsZeroAvailableWhenNodePlanDisabled() {
        ProductEntity nodeProduct = product(8L, "NODE_SUBSCRIPTION", "ON_SALE");
        when(productMapper.selectById(8L)).thenReturn(nodeProduct);
        when(nodePlanService.isEnabled(8L)).thenReturn(false, true);
        when(inventoryService.countAvailable(8L)).thenReturn(15L);

        assertThat(catalogService.getAdmin(8L).availableCount()).isEqualTo(0L);
        assertThat(catalogService.getAdmin(8L).availableCount()).isEqualTo(15L);
    }

    @Test
    void listOnSaleBatchesNodePlanLookupAndMapsAvailability() {
        ProductEntity account = product(1L, "ACCOUNT", "ON_SALE");
        ProductEntity nodeEnabled = product(2L, "NODE_SUBSCRIPTION", "ON_SALE");
        ProductEntity nodeDisabled = product(3L, "NODE_SUBSCRIPTION", "ON_SALE");

        Page<ProductEntity> page = new Page<>(1, 10, 3);
        page.setRecords(List.of(account, nodeEnabled, nodeDisabled));
        when(productMapper.selectPage(any(), any())).thenReturn(page);
        when(nodePlanService.findEnabledProductIds(List.of(2L, 3L))).thenReturn(Set.of(2L));
        when(inventoryService.countAvailable(1L)).thenReturn(5L);
        when(inventoryService.countAvailable(2L)).thenReturn(9L);

        ListResponse<ProductView> result = catalogService.listOnSale(null, 1, 10);

        verify(nodePlanService).findEnabledProductIds(List.of(2L, 3L));
        verify(inventoryService, never()).countAvailable(3L);
        assertThat(result.data()).extracting(ProductView::id, ProductView::availableCount)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple(1L, 5L),
                        org.assertj.core.groups.Tuple.tuple(2L, 9L),
                        org.assertj.core.groups.Tuple.tuple(3L, 0L));
    }

    private static CategoryEntity category(long id) {
        CategoryEntity entity = new CategoryEntity();
        entity.setId(id);
        entity.setName("Cat-" + id);
        entity.setStatus("ENABLED");
        return entity;
    }

    private static ProductEntity product(long id, String deliveryType, String status) {
        ProductEntity entity = new ProductEntity();
        entity.setId(id);
        entity.setCategoryId(3L);
        entity.setName("Prod-" + id);
        entity.setPriceFen(1990);
        entity.setDeliveryType(deliveryType);
        entity.setStatus(status);
        return entity;
    }
}
