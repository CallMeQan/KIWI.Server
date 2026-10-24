package com.callmeqan.utils;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;

public final class CryptoManager {
    private static final int RSA_KEY_SIZE = 2048;
    private static final int AES_KEY_SIZE = 256;
    private static final int AES_IV_SIZE = 16;

    private final KeyPair rsaKeyPair;

    public CryptoManager() throws NoSuchAlgorithmException {
        KeyPairGenerator gen = KeyPairGenerator.getInstance("RSA");
        gen.initialize(RSA_KEY_SIZE, new SecureRandom());
        this.rsaKeyPair = gen.generateKeyPair();
    }

    /** Returns the Base64-encoded RSA public key to share with peers. */
    public String getPublicKeyBase64() {
        return Base64.getEncoder().encodeToString(rsaKeyPair.getPublic().getEncoded());
    }

    /** Encrypt a plaintext message for a recipient identified by their Base64-encoded RSA public key. */
    public String encrypt(String plaintext, String recipientPublicKeyBase64) throws Exception {
        PublicKey recipientKey = KeyFactory.getInstance("RSA")
                .generatePublic(new X509EncodedKeySpec(Base64.getDecoder().decode(recipientPublicKeyBase64)));

        // Generate random AES-256 session key and IV
        KeyGenerator aesGen = KeyGenerator.getInstance("AES");
        aesGen.init(AES_KEY_SIZE, new SecureRandom());
        SecretKey aesKey = aesGen.generateKey();
        byte[] iv = new byte[AES_IV_SIZE];
        new SecureRandom().nextBytes(iv);

        // Encrypt plaintext with AES-CBC
        Cipher aesCipher = Cipher.getInstance("AES/CBC/PKCS5Padding");
        aesCipher.init(Cipher.ENCRYPT_MODE, aesKey, new IvParameterSpec(iv));
        byte[] ciphertext = aesCipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));

        // Encrypt AES key with recipient's RSA public key
        Cipher rsaCipher = Cipher.getInstance("RSA/ECB/PKCS1Padding");
        rsaCipher.init(Cipher.ENCRYPT_MODE, recipientKey);
        byte[] encryptedAesKey = rsaCipher.doFinal(aesKey.getEncoded());

        // Wire format: base64(encryptedAesKey) : base64(iv) : base64(ciphertext)
        return Base64.getEncoder().encodeToString(encryptedAesKey) + ":"
                + Base64.getEncoder().encodeToString(iv) + ":"
                + Base64.getEncoder().encodeToString(ciphertext);
    }

    /** Decrypt an encrypted payload received from a sender. */
    public String decrypt(String encryptedPayload) throws Exception {
        String[] parts = encryptedPayload.split(":");
        if (parts.length != 3) throw new IllegalArgumentException("Invalid encrypted payload format");

        byte[] encryptedAesKey = Base64.getDecoder().decode(parts[0]);
        byte[] iv = Base64.getDecoder().decode(parts[1]);
        byte[] ciphertext = Base64.getDecoder().decode(parts[2]);

        // Decrypt AES key with our RSA private key
        Cipher rsaCipher = Cipher.getInstance("RSA/ECB/PKCS1Padding");
        rsaCipher.init(Cipher.DECRYPT_MODE, rsaKeyPair.getPrivate());
        byte[] aesKeyBytes = rsaCipher.doFinal(encryptedAesKey);
        SecretKey aesKey = new SecretKeySpec(aesKeyBytes, "AES");

        // Decrypt plaintext with AES-CBC
        Cipher aesCipher = Cipher.getInstance("AES/CBC/PKCS5Padding");
        aesCipher.init(Cipher.DECRYPT_MODE, aesKey, new IvParameterSpec(iv));
        byte[] plainBytes = aesCipher.doFinal(ciphertext);

        return new String(plainBytes, StandardCharsets.UTF_8);
    }

    /** Verify that a Base64 string is a valid RSA public key. */
    public static boolean isValidPublicKey(String base64) {
        try {
            KeyFactory.getInstance("RSA").generatePublic(new X509EncodedKeySpec(Base64.getDecoder().decode(base64)));
            return true;
        } catch (Exception e) {
            return false;
        }
    }
}

