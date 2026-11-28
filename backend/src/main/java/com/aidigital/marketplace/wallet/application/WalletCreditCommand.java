package com.aidigital.marketplace.wallet.application;

public record WalletCreditCommand(
        Long userId,
        int amountFen,
        String type,
        String bizNo,
        String remark,
        Long operatorUserId,
        String source,
        String idempotencyKey) {

    public static WalletCreditCommand of(Long userId, int amountFen, String type, String bizNo, String remark) {
        return new WalletCreditCommand(userId, amountFen, type, bizNo, remark, null, null, null);
    }
}
