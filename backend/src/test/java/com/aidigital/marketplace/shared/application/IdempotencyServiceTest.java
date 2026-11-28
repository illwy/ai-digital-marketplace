package com.aidigital.marketplace.shared.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.aidigital.marketplace.shared.infrastructure.entity.IdempotencyEntity;
import com.aidigital.marketplace.shared.infrastructure.mapper.IdempotencyMapper;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.fasterxml.jackson.databind.ObjectMapper;

@ExtendWith(MockitoExtension.class)
class IdempotencyServiceTest {

    @Mock
    private IdempotencyMapper mapper;

    private IdempotencyService service;

    @BeforeEach
    void setUp() {
        service = new IdempotencyService(mapper, new ObjectMapper());
        lenient().when(mapper.selectOne(any(Wrapper.class))).thenReturn(null);
    }

    @Test
    void scopesKeyByUserOperationAndTargetOrder() {
        service.run("same-key", "PAY_ORDER", 8L, 11L, java.util.Map.of("channel", "WALLET"), String.class, () -> "a");
        service.run("same-key", "PAY_ORDER", 8L, 12L, java.util.Map.of("channel", "WALLET"), String.class, () -> "b");

        ArgumentCaptor<IdempotencyEntity> captor = ArgumentCaptor.forClass(IdempotencyEntity.class);
        verify(mapper, times(2)).insert(captor.capture());
        assertThat(captor.getAllValues())
                .extracting(IdempotencyEntity::getIdempotencyKey)
                .allMatch(key -> key.matches("[0-9a-f]{64}"))
                .doesNotHaveDuplicates();
    }

    @Test
    void scopesAdminWalletCreditByOperatorAndTargetUser() {
        service.run(
                "same-key",
                "ADMIN_WALLET_CREDIT",
                1L,
                9L,
                java.util.Map.of("amountFen", 100),
                String.class,
                () -> "first");
        service.run(
                "same-key",
                "ADMIN_WALLET_CREDIT",
                1L,
                10L,
                java.util.Map.of("amountFen", 100),
                String.class,
                () -> "second");

        ArgumentCaptor<IdempotencyEntity> captor = ArgumentCaptor.forClass(IdempotencyEntity.class);
        verify(mapper, times(2)).insert(captor.capture());
        assertThat(captor.getAllValues())
                .extracting(IdempotencyEntity::getIdempotencyKey)
                .allMatch(key -> key.matches("[0-9a-f]{64}"))
                .doesNotHaveDuplicates();
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {
            "a b", "a\tb", "a\nb", "a\u00a0b", "a\u2003b", "a\u202fb", "a\u200bb", "\u202ekey",
            "\tkey", "key\r", "\000key", "key\u007f", "key\u0085", "\u2003key"
    })
    void rejectsWhitespaceAndControlsIncludingEdges(String key) {
        org.assertj.core.api.Assertions.assertThatThrownBy(
                        () -> service.run(key, "body", String.class, () -> "should not run"))
                .isInstanceOf(com.aidigital.marketplace.shared.web.ApiException.class)
                .satisfies(ex -> {
                    var api = (com.aidigital.marketplace.shared.web.ApiException) ex;
                    assertThat(api.getStatus()).isEqualTo(org.springframework.http.HttpStatus.UNPROCESSABLE_ENTITY);
                    assertThat(api.getCode()).isEqualTo("IDEMPOTENCY_KEY_INVALID");
                });
        org.mockito.Mockito.verifyNoInteractions(mapper);
    }

    @Test
    void rejectsMoreThan128CharactersBeforeExecutingAction() {
        org.assertj.core.api.Assertions.assertThatThrownBy(
                        () -> service.run("x".repeat(129), "body", String.class, () -> "should not run"))
                .isInstanceOf(com.aidigital.marketplace.shared.web.ApiException.class);
        org.mockito.Mockito.verifyNoInteractions(mapper);
    }

    @Test
    void trimsSpacesAndBoundsLongUnscopedKeys() {
        service.run("  key  ", "body", String.class, () -> "ok");
        service.run("x".repeat(128), "body", String.class, () -> "ok");
        ArgumentCaptor<IdempotencyEntity> captor = ArgumentCaptor.forClass(IdempotencyEntity.class);
        verify(mapper, times(2)).insert(captor.capture());
        assertThat(captor.getAllValues().get(0).getIdempotencyKey()).isEqualTo("key");
        assertThat(captor.getAllValues().get(1).getIdempotencyKey()).matches("[0-9a-f]{64}");
    }

}
