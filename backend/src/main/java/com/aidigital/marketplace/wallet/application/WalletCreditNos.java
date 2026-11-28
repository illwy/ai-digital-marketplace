package com.aidigital.marketplace.wallet.application;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

public final class WalletCreditNos {

    private WalletCreditNos() {}

    public static String adminCredit(long operatorUserId, long targetUserId, String idempotencyKey) {
        String material = operatorUserId + ":WALLET_CREDIT:" + targetUserId + ":" + idempotencyKey;
        return "WCR" + sha256(material).substring(0, 29);
    }

    private static String sha256(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }
}
