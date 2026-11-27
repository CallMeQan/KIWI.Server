package com.kiwi.server.service.invite;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.HexFormat;

public final class InviteCodeGenerator {
    public static final int CODE_CHARS = 12;
    private static final char[] ALPHABET =
            "0123456789ABCDEFGHJKMNPQRSTVWXYZ".toCharArray();
    private static final SecureRandom RANDOM = new SecureRandom();

    private InviteCodeGenerator() {
    }

    public static String generate() {
        char[] code = new char[CODE_CHARS];
        for (int i = 0; i < code.length; i++) {
            code[i] = ALPHABET[RANDOM.nextInt(ALPHABET.length)];
        }
        return new String(code);
    }

    public static String normalize(String rawCode) {
        if (rawCode == null || rawCode.isBlank()) {
            throw new IllegalArgumentException("Invite code is required");
        }
        StringBuilder normalized = new StringBuilder(rawCode.length());
        for (int i = 0; i < rawCode.length(); i++) {
            char value = rawCode.charAt(i);
            if (value == '-' || Character.isWhitespace(value)) {
                continue;
            }
            normalized.append(Character.toUpperCase(value));
        }
        return normalized.toString();
    }

    public static boolean hasValidShape(String normalizedCode) {
        if (normalizedCode == null || normalizedCode.length() != CODE_CHARS) {
            return false;
        }
        for (int i = 0; i < normalizedCode.length(); i++) {
            if (!isAlphabetCharacter(normalizedCode.charAt(i))) {
                return false;
            }
        }
        return true;
    }

    public static String hash(String normalizedCode) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hashed = digest.digest(normalizedCode.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hashed);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    }

    private static boolean isAlphabetCharacter(char value) {
        for (char allowed : ALPHABET) {
            if (allowed == value) {
                return true;
            }
        }
        return false;
    }
}
