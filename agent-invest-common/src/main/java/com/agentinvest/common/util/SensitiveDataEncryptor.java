package com.agentinvest.common.util;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;
import jakarta.annotation.PostConstruct;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.security.spec.KeySpec;
import java.util.Base64;

/**
 * 敏感数据加密工具
 * 使用 AES-256-GCM 加密算法
 * 用于加密 API Key、密码等敏感信息
 */
@Slf4j
@Component
public class SensitiveDataEncryptor {

    private static final String ALGORITHM = "AES/GCM/NoPadding";
    private static final int GCM_IV_LENGTH = 12;
    private static final int GCM_TAG_LENGTH = 128;
    private static final int SALT_LENGTH = 16;
    private static final int ITERATION_COUNT = 65536;
    private static final int KEY_LENGTH = 256;
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    // 加密标识前缀
    private static final String ENCRYPTED_PREFIX = "ENC:";
    private static final String INSECURE_DEFAULT_KEY_PREFIX = "agent-invest-default-key";

    @Value("${app.security.encryption-key:}")
    private String masterKey;

    @PostConstruct
    void validateMasterKey() {
        if (masterKey == null || masterKey.isBlank() || masterKey.startsWith(INSECURE_DEFAULT_KEY_PREFIX)) {
            throw new IllegalStateException("app.security.encryption-key must be configured with a non-default value");
        }
    }

    /**
     * 加密敏感数据
     * 
     * @param plainText 明文
     * @return 加密后的密文（Base64 编码）
     */
    public String encrypt(String plainText) {
        if (plainText == null || plainText.isBlank()) {
            return plainText;
        }

        // 如果已经加密过，直接返回
        if (plainText.startsWith(ENCRYPTED_PREFIX)) {
            return plainText;
        }

        try {
            // 生成随机盐和 IV
            byte[] salt = generateRandomBytes(SALT_LENGTH);
            byte[] iv = generateRandomBytes(GCM_IV_LENGTH);

            // 派生密钥
            SecretKey secretKey = deriveKey(masterKey, salt);

            // 执行加密
            Cipher cipher = Cipher.getInstance(ALGORITHM);
            GCMParameterSpec parameterSpec = new GCMParameterSpec(GCM_TAG_LENGTH, iv);
            cipher.init(Cipher.ENCRYPT_MODE, secretKey, parameterSpec);
            byte[] cipherText = cipher.doFinal(plainText.getBytes(StandardCharsets.UTF_8));

            // 组合: salt + iv + cipherText
            ByteBuffer byteBuffer = ByteBuffer.allocate(salt.length + iv.length + cipherText.length);
            byteBuffer.put(salt);
            byteBuffer.put(iv);
            byteBuffer.put(cipherText);

            // Base64 编码并添加前缀
            return ENCRYPTED_PREFIX + Base64.getEncoder().encodeToString(byteBuffer.array());

        } catch (Exception ex) {
            log.error("encryption_failed message={}", ex.getMessage(), ex);
            throw new RuntimeException("数据加密失败", ex);
        }
    }

    /**
     * 解密敏感数据
     * 
     * @param encryptedText 密文（Base64 编码）
     * @return 解密后的明文
     */
    public String decrypt(String encryptedText) {
        if (encryptedText == null || encryptedText.isBlank()) {
            return encryptedText;
        }

        // 如果没有加密前缀，可能是明文，直接返回
        if (!encryptedText.startsWith(ENCRYPTED_PREFIX)) {
            return encryptedText;
        }

        try {
            // 移除前缀并解码
            String base64Data = encryptedText.substring(ENCRYPTED_PREFIX.length());
            byte[] decodedData = Base64.getDecoder().decode(base64Data);

            // 提取 salt, iv, cipherText
            ByteBuffer byteBuffer = ByteBuffer.wrap(decodedData);
            byte[] salt = new byte[SALT_LENGTH];
            byte[] iv = new byte[GCM_IV_LENGTH];
            byte[] cipherText = new byte[decodedData.length - SALT_LENGTH - GCM_IV_LENGTH];

            byteBuffer.get(salt);
            byteBuffer.get(iv);
            byteBuffer.get(cipherText);

            // 派生密钥
            SecretKey secretKey = deriveKey(masterKey, salt);

            // 执行解密
            Cipher cipher = Cipher.getInstance(ALGORITHM);
            GCMParameterSpec parameterSpec = new GCMParameterSpec(GCM_TAG_LENGTH, iv);
            cipher.init(Cipher.DECRYPT_MODE, secretKey, parameterSpec);
            byte[] plainText = cipher.doFinal(cipherText);

            return new String(plainText, StandardCharsets.UTF_8);

        } catch (Exception ex) {
            log.error("decryption_failed message={}", ex.getMessage(), ex);
            throw new RuntimeException("数据解密失败", ex);
        }
    }

    /**
     * 检查是否已加密
     */
    public boolean isEncrypted(String text) {
        return text != null && text.startsWith(ENCRYPTED_PREFIX);
    }

    /**
     * 使用 PBKDF2 派生密钥
     */
    private SecretKey deriveKey(String password, byte[] salt) throws Exception {
        SecretKeyFactory factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256");
        KeySpec spec = new PBEKeySpec(password.toCharArray(), salt, ITERATION_COUNT, KEY_LENGTH);
        SecretKey tmp = factory.generateSecret(spec);
        return new SecretKeySpec(tmp.getEncoded(), "AES");
    }

    /**
     * 生成随机字节数组
     */
    private byte[] generateRandomBytes(int length) {
        byte[] bytes = new byte[length];
        SECURE_RANDOM.nextBytes(bytes);
        return bytes;
    }
}
