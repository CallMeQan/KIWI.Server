package com.kiwi.server;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Guards the blind-relay invariant. Server layers that handle user content must
 * not import content cryptography or decode opaque key material.
 */
class SecurityInvariantTest {
    private static final Path SOURCE_ROOT = Path.of("src/main/java/com/kiwi/server");
    private static final Set<String> SCANNED_PACKAGES = Set.of(
            "service", "http", "dao", "delivery", "invite", "ws");
    private static final List<String> FORBIDDEN_IMPORTS = List.of(
            "javax.crypto.Cipher",
            "java.security.Signature",
            "java.security.KeyFactory",
            "java.security.MessageDigest",
            "java.util.Base64.getDecoder",
            "java.util.Base64.getMimeDecoder");
    private static final Set<String> ALLOWED_HASHERS = Set.of(
            "TokenHasher.java", "InviteCodeGenerator.java");

    @Test
    void noContentCryptoOutsideTheTokenHasher() throws IOException {
        assertTrue(Files.isDirectory(SOURCE_ROOT),
                "Source root not found: " + SOURCE_ROOT.toAbsolutePath());

        List<String> violations = new ArrayList<>();
        for (String packageName : SCANNED_PACKAGES) {
            Path packageDir = SOURCE_ROOT.resolve(packageName);
            if (Files.notExists(packageDir)) {
                continue;
            }
            try (Stream<Path> files = Files.walk(packageDir)) {
                for (Path file : files.filter(path -> path.toString().endsWith(".java"))
                        .toList()) {
                    scan(file, violations);
                }
            }
        }

        assertTrue(violations.isEmpty(),
                "Blind-relay invariant violations:\n" + String.join("\n", violations));
    }

    private static void scan(Path file, List<String> violations) throws IOException {
        boolean hasher = ALLOWED_HASHERS.contains(file.getFileName().toString());
        String source = Files.readString(file);
        for (String forbidden : FORBIDDEN_IMPORTS) {
            if (hasher && "java.security.MessageDigest".equals(forbidden)) {
                continue;
            }
            if (source.contains(forbidden)) {
                violations.add(file + " contains " + forbidden);
            }
        }
    }
}
