package com.aidigital.marketplace.cms.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.List;

import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;

import com.aidigital.marketplace.cms.api.dto.AnnouncementView;
import com.aidigital.marketplace.cms.api.dto.AnnouncementWriteRequest;
import com.aidigital.marketplace.cms.infrastructure.entity.AnnouncementEntity;
import com.aidigital.marketplace.cms.infrastructure.mapper.AnnouncementMapper;
import com.aidigital.marketplace.shared.web.ApiException;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;

@ExtendWith(MockitoExtension.class)
class AnnouncementServiceTest {

    @BeforeAll
    static void initMybatisPlusLambdaCache() {
        MybatisConfiguration configuration = new MybatisConfiguration();
        configuration.setMapUnderscoreToCamelCase(true);
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(configuration, "");
        TableInfoHelper.initTableInfo(assistant, AnnouncementEntity.class);
    }

    @Mock
    private AnnouncementMapper announcementMapper;

    private AnnouncementService announcementService;

    @BeforeEach
    void setUp() {
        announcementService = new AnnouncementService(announcementMapper);
    }

    @Test
    void createEnabledAnnouncementSetsPublishedAt() {
        AnnouncementView view = announcementService.create(
                new AnnouncementWriteRequest("系统维护", "今晚 23:00 维护", "ENABLED"));

        ArgumentCaptor<AnnouncementEntity> captor = ArgumentCaptor.forClass(AnnouncementEntity.class);
        verify(announcementMapper).insert(captor.capture());
        assertThat(captor.getValue().getPublishedAt()).isNotNull();
        assertThat(view.publishedAt()).isNotNull();
        assertThat(view.status()).isEqualTo("ENABLED");
    }

    @Test
    void createDisabledAnnouncementLeavesPublishedAtNull() {
        AnnouncementView view = announcementService.create(
                new AnnouncementWriteRequest("草稿公告", "待发布内容", "DISABLED"));

        ArgumentCaptor<AnnouncementEntity> captor = ArgumentCaptor.forClass(AnnouncementEntity.class);
        verify(announcementMapper).insert(captor.capture());
        assertThat(captor.getValue().getPublishedAt()).isNull();
        assertThat(view.publishedAt()).isNull();
        assertThat(view.status()).isEqualTo("DISABLED");
    }

    @Test
    void updateDisabledToEnabledSetsPublishedAtAndSubsequentUpdatePreservesIt() {
        AnnouncementEntity entity = new AnnouncementEntity();
        entity.setId(4L);
        entity.setTitle("草稿");
        entity.setBody("v1");
        entity.setStatus("DISABLED");
        when(announcementMapper.selectById(4L)).thenReturn(entity);

        AnnouncementView firstEnable = announcementService.update(
                4L, new AnnouncementWriteRequest("发布", "v2", "ENABLED"));
        LocalDateTime initialPublishedAt = firstEnable.publishedAt();
        assertThat(initialPublishedAt).isNotNull();

        LocalDateTime fixedTime = LocalDateTime.of(2026, 11, 20, 10, 0);
        entity.setPublishedAt(fixedTime);
        AnnouncementView secondUpdate = announcementService.update(
                4L, new AnnouncementWriteRequest("再编辑", "v3", "ENABLED"));

        assertThat(secondUpdate.publishedAt()).isEqualTo(fixedTime);
        verify(announcementMapper, org.mockito.Mockito.times(2)).updateById(entity);
    }

    @Test
    void updateMissingAnnouncementThrowsNotFound() {
        when(announcementMapper.selectById(99L)).thenReturn(null);

        assertThatThrownBy(() -> announcementService.update(
                99L, new AnnouncementWriteRequest("不存在", "body", "ENABLED")))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException api = (ApiException) ex;
                    assertThat(api.getStatus()).isEqualTo(HttpStatus.NOT_FOUND);
                    assertThat(api.getCode()).isEqualTo("ANNOUNCEMENT_NOT_FOUND");
                });
    }

    @Test
    void listEnabledQueriesOnlyEnabledAnnouncements() {
        AnnouncementEntity enabled = new AnnouncementEntity();
        enabled.setId(1L);
        enabled.setTitle("公告");
        enabled.setBody("正文");
        enabled.setStatus("ENABLED");
        when(announcementMapper.selectList(any())).thenReturn(List.of(enabled));

        List<AnnouncementView> items = announcementService.listEnabled();

        ArgumentCaptor<LambdaQueryWrapper<AnnouncementEntity>> queryCaptor = ArgumentCaptor.forClass(LambdaQueryWrapper.class);
        verify(announcementMapper).selectList(queryCaptor.capture());
        assertThat(queryCaptor.getValue().getSqlSegment()).contains("status");
        assertThat(queryCaptor.getValue().getParamNameValuePairs().values()).contains("ENABLED");
        assertThat(items).hasSize(1);
    }
}
