package com.aidigital.marketplace.wallet.application;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class WalletCreditNosTest {

    @Test
    void sameAdminTargetAndKeyProduceSameBizNo() {
        String first = WalletCreditNos.adminCredit(1L, 9L, "key-1");
        String second = WalletCreditNos.adminCredit(1L, 9L, "key-1");
        assertThat(first).isEqualTo(second);
        assertThat(first).startsWith("WCR").hasSize(32);
    }

    @Test
    void differentKeysProduceDifferentBizNos() {
        assertThat(WalletCreditNos.adminCredit(1L, 9L, "key-1"))
                .isNotEqualTo(WalletCreditNos.adminCredit(1L, 9L, "key-2"));
    }
}
