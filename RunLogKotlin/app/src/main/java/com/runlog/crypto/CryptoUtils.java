package com.runlog.crypto;

import com.runlog.core.crypto.YunCrypto;

/**
 * Thin Android-side facade delegating all crypto/codec/redaction primitives to :core YunCrypto.
 */
public final class CryptoUtils {
    private CryptoUtils() {
    }

    public static String md5Lower(String text) {
        return YunCrypto.md5Lower(text);
    }

    public static String requestSign(String platform, long utc, String uuid, String md5Key) {
        return YunCrypto.requestSign(platform, utc, uuid, md5Key);
    }

    public static String generateSm4KeyBase64() {
        return YunCrypto.generateSm4KeyBase64();
    }

    public static String sm4EncryptBase64(String plain, String keyBase64) {
        return YunCrypto.sm4EncryptBase64(plain, keyBase64);
    }

    public static String sm4EncryptBase64(byte[] input, String keyBase64) {
        return YunCrypto.sm4EncryptBase64(input, keyBase64);
    }

    public static String sm4DecryptBase64ToString(String encryptedBase64, String keyBase64) {
        return YunCrypto.sm4DecryptBase64ToString(encryptedBase64, keyBase64);
    }

    public static byte[] sm4DecryptBase64(String encryptedBase64, String keyBase64) {
        return YunCrypto.sm4DecryptBase64(encryptedBase64, keyBase64);
    }

    public static String sm2EncryptBase64(String plainText, String publicKeyBase64) {
        return YunCrypto.sm2EncryptBase64(plainText, publicKeyBase64);
    }

    public static byte[] gzipApk(byte[] raw) {
        return YunCrypto.gzipApk(raw);
    }

    public static String decodeResponse(String rawText, String sm4KeyBase64) {
        return YunCrypto.decodeResponse(rawText, sm4KeyBase64);
    }
}
