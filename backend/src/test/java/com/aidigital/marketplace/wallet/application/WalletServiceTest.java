package com.aidigital.marketplace.wallet.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;

import com.aidigital.marketplace.shared.web.ApiException;
import com.aidigital.marketplace.wallet.api.dto.WalletView;
import com.aidigital.marketplace.wallet.infrastructure.entity.WalletEntity;
import com.aidigital.marketplace.wallet.infrastructure.entity.WalletLogEntity;
import com.aidigital.marketplace.wallet.infrastructure.mapper.WalletLogMapper;
import com.aidigital.marketplace.wallet.infrastructure.mapper.WalletMapper;
import com.baomidou.mybatisplus.core.conditions.Wrapper;

@ExtendWith(MockitoExtension.class)
class WalletServiceTest {

    @Mock
    private WalletMapper walletMapper;

    @Mock
    private WalletLogMapper walletLogMapper;

    private WalletService walletService;

    @BeforeEach
    void setUp() {
        walletService = new WalletService(walletMapper, walletLogMapper, true);
    }

    @Test
    void creditRejectsAdminCreditWithoutBizNo() {
        assertThatThrownBy(() -> walletService.credit(9L, 100, "CREDIT", null, "管理员入账"))
                .isInstanceOf(ApiException.class)
                .extracting(ex -> ((ApiException) ex).getCode())
                .isEqualTo("WALLET_OPERATOR_REQUIRED");
        verify(walletMapper, never()).credit(eq(9L), anyInt());
    }

    @Test
    void creditRejectsAdminCreditWithoutOperatorEvenWhenBizNoPresent() {
        assertThatThrownBy(() -> walletService.credit(9L, 100, "CREDIT", "WCR123", "管理员入账"))
                .isInstanceOf(ApiException.class)
                .extracting(ex -> ((ApiException) ex).getCode())
                .isEqualTo("WALLET_OPERATOR_REQUIRED");
        verify(walletMapper, never()).credit(eq(9L), anyInt());
    }

    @Test
    void adminCreditWritesOperatorSourceBizNoAndIdempotencyKey() {
        WalletEntity wallet = wallet(1L, 9L, 0);
        stubExistingWallet(wallet);
        when(walletMapper.credit(9L, 100)).thenAnswer(invocation -> {
            wallet.setBalanceFen(wallet.getBalanceFen() + invocation.getArgument(1, Integer.class));
            return 1;
        });
        when(walletLogMapper.selectOne(any(Wrapper.class))).thenReturn(null);

        WalletCreditCommand command = new WalletCreditCommand(
                9L, 100, "CREDIT", "WCRabc", "管理员入账", 1L, "ADMIN", "key-1");
        WalletView view = walletService.credit(command);

        assertThat(view.balanceFen()).isEqualTo(100);
        ArgumentCaptor<WalletLogEntity> captor = ArgumentCaptor.forClass(WalletLogEntity.class);
        verify(walletLogMapper).insert(captor.capture());
        WalletLogEntity log = captor.getValue();
        assertThat(log.getType()).isEqualTo("CREDIT");
        assertThat(log.getBizNo()).isEqualTo("WCRabc");
        assertThat(log.getOperatorUserId()).isEqualTo(1L);
        assertThat(log.getSource()).isEqualTo("ADMIN");
        assertThat(log.getIdempotencyKey()).isEqualTo("key-1");
        assertThat(log.getChangeFen()).isEqualTo(100);
        assertThat(log.getBalanceAfterFen()).isEqualTo(100);
    }

    @Test
    void adminCreditDoesNotIncreaseBalanceWhenBizNoAlreadyRecorded() {
        WalletEntity wallet = wallet(1L, 9L, 100);
        stubExistingWallet(wallet);
        WalletLogEntity existing = new WalletLogEntity();
        existing.setUserId(9L);
        existing.setType("CREDIT");
        existing.setChangeFen(100);
        existing.setBalanceAfterFen(100);
        existing.setBizNo("WCRabc");
        when(walletLogMapper.selectOne(any(Wrapper.class))).thenReturn(existing);

        WalletView view = walletService.credit(
                new WalletCreditCommand(9L, 100, "CREDIT", "WCRabc", "管理员入账", 1L, "ADMIN", "key-1"));

        assertThat(view.balanceFen()).isEqualTo(100);
        verify(walletMapper, never()).credit(eq(9L), anyInt());
        verify(walletLogMapper, never()).insert(any(WalletLogEntity.class));
    }

    @Test
    void sandboxTopupStillAllowsNullBizNo() {
        WalletEntity wallet = wallet(1L, 9L, 0);
        stubExistingWallet(wallet);
        when(walletMapper.credit(9L, 50)).thenAnswer(invocation -> {
            wallet.setBalanceFen(wallet.getBalanceFen() + invocation.getArgument(1, Integer.class));
            return 1;
        });

        WalletView view = walletService.credit(9L, 50, "SANDBOX_TOPUP", null, "沙箱充值");

        assertThat(view.balanceFen()).isEqualTo(50);
        ArgumentCaptor<WalletLogEntity> captor = ArgumentCaptor.forClass(WalletLogEntity.class);
        verify(walletLogMapper).insert(captor.capture());
        assertThat(captor.getValue().getBizNo()).isNull();
        verify(walletLogMapper, never()).selectOne(any(Wrapper.class));
    }

    @Test
    void creditBizNoConflictWhenExistingLogDoesNotMatch() {
        WalletEntity wallet = wallet(1L, 9L, 200);
        stubExistingWallet(wallet);
        WalletLogEntity existing = new WalletLogEntity();
        existing.setUserId(8L);
        existing.setType("CREDIT");
        existing.setChangeFen(100);
        existing.setBizNo("WCRabc");
        when(walletLogMapper.selectOne(any(Wrapper.class))).thenReturn(existing);

        assertThatThrownBy(() -> walletService.credit(
                        new WalletCreditCommand(9L, 100, "CREDIT", "WCRabc", "管理员入账", 1L, "ADMIN", "key-1")))
                .isInstanceOf(ApiException.class)
                .extracting(ex -> ((ApiException) ex).getStatus())
                .isEqualTo(HttpStatus.CONFLICT);
        verify(walletMapper, never()).credit(eq(9L), anyInt());
    }

    private void stubExistingWallet(WalletEntity wallet) {
        when(walletMapper.selectOne(any(Wrapper.class))).thenReturn(wallet);
        when(walletMapper.lockByUserId(wallet.getUserId())).thenReturn(wallet);
    }

    private static WalletEntity wallet(long id, long userId, int balanceFen) {
        WalletEntity entity = new WalletEntity();
        entity.setId(id);
        entity.setUserId(userId);
        entity.setBalanceFen(balanceFen);
        return entity;
    }
}
