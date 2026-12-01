package dev.payvouch.storage.postgres;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.payvouch.core.security.CachedSecretSource;
import dev.payvouch.core.security.LogRedactor;
import dev.payvouch.core.security.SecretGuard;
import dev.payvouch.core.security.SecretSource;
import dev.payvouch.core.security.SecretString;
import dev.payvouch.core.security.Sensitive;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

/** T-P1.1-S2-U/I/S: secrets, redaction, safe logging. */
class SecurityTest {

    private static java.nio.file.Path coreClassesDir() {
        java.nio.file.Path dir = java.nio.file.Paths.get("payvouch-core", "target", "classes");
        if (!java.nio.file.Files.isDirectory(dir))
            dir = java.nio.file.Paths.get("..", "payvouch-core", "target", "classes");
        return dir;
    }

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Test
    void secretStringNeverPrintsOrSerialises() {
        SecretString s = new SecretString("sk_test_supersecretvalue123");
        assertEquals("[REDACTED]", s.toString());
        // Serialisation must fail or not leak the value.
        try {
            String json = MAPPER.writeValueAsString(s);
            assertFalse(json.contains("sk_test_supersecretvalue123"));
        } catch (Exception expected) {
            // C# asserts JsonSerializer.Serialize throws; Jackson failing on an empty bean is equivalent.
        }
        assertEquals("sk_test_supersecretvalue123", s.reveal());
    }

    @Test
    void sensitiveNeverPrintsOrSerialises() {
        Sensitive<String> s = new Sensitive<>("payer-123");
        assertEquals("[REDACTED]", s.toString());
        try {
            String json = MAPPER.writeValueAsString(s);
            assertFalse(json.contains("payer-123"));
        } catch (Exception expected) {
            // Serialisation failing is acceptable; leaking is not.
        }
        assertEquals("payer-123", s.reveal());
    }

    @Test
    void logRedactorRedactsCardNumbersKeyPrefixesAndAssignments() {
        assertEquals("card [REDACTED] declined",
                LogRedactor.redact("card 4111 1111 1111 1111 declined"));
        assertFalse(LogRedactor.redact("card 4111 1111 1111 1111 declined").contains("4111"));
        assertEquals("key [REDACTED]", LogRedactor.redact("key sk_live_abc123def456ghi789jkl"));
        assertEquals("api_key: [REDACTED]",
                LogRedactor.redact("api_key: \"supersecretvalue123456\""));
        assertEquals("order 12345 ok", LogRedactor.redact("order 12345 ok"));
    }

    @Test
    void secretGuardRefusesLiveKeyInDevelopment() {
        assertThrows(IllegalStateException.class, () ->
                SecretGuard.ensureNotLiveInDevelopment("Development",
                        new SecretString("sk_live_abc123"), "provider.key"));
        SecretGuard.ensureNotLiveInDevelopment("Development",
                new SecretString("sk_test_abc123"), "provider.key"); // test key OK
        SecretGuard.ensureNotLiveInDevelopment("Production",
                new SecretString("sk_live_abc123"), "provider.key"); // prod OK
    }

    private static final class MutableSecretSource implements SecretSource {
        volatile String value = "first";

        @Override
        public CompletableFuture<SecretString> get(String name) {
            return CompletableFuture.completedFuture(new SecretString(value));
        }
    }

    @Test
    void cachedSecretSourcePicksUpRotationAfterTtl() {
        MutableSecretSource inner = new MutableSecretSource();
        AtomicReference<Instant> now = new AtomicReference<>(Instant.now());
        CachedSecretSource cache = new CachedSecretSource(inner, Duration.ofMinutes(5), now::get);
        assertEquals("first", cache.get("k").join().reveal());
        inner.value = "second"; // rotate
        assertEquals("first", cache.get("k").join().reveal()); // still cached
        now.set(now.get().plus(Duration.ofMinutes(6)));
        assertEquals("second", cache.get("k").join().reveal()); // rotation picked up
        cache.invalidate();
        inner.value = "third";
        assertEquals("third", cache.get("k").join().reveal()); // immediate hook
    }

    @Test
    void noPublicApiAcceptsCardNumberCvvOrPin() throws Exception {
        String[] forbidden = {"cardnumber", "card_number", "cvv", "cvc", "pin", "pan"};
        // Scan compiled core classes for public method parameter names.
        java.nio.file.Path classes = coreClassesDir();
        assertTrue(java.nio.file.Files.isDirectory(classes), "payvouch-core classes not compiled");
        List<String> violations = new ArrayList<>();
        try (java.util.stream.Stream<java.nio.file.Path> paths = java.nio.file.Files.walk(classes)) {
            for (java.nio.file.Path p : paths.filter(f -> f.toString().endsWith(".class")).toList()) {
                String rel = classes.relativize(p).toString()
                        .replace('\\', '/').replace('/', '.').replace(".class", "");
                if (rel.contains("$")) continue; // skip nested/inner classes for simplicity of name mapping
                Class<?> type;
                try {
                    type = Class.forName(rel, false, getClass().getClassLoader());
                } catch (Throwable t) {
                    continue;
                }
                if (!java.lang.reflect.Modifier.isPublic(type.getModifiers())) continue;
                for (java.lang.reflect.Method method : type.getDeclaredMethods()) {
                    if (!java.lang.reflect.Modifier.isPublic(method.getModifiers())) continue;
                    for (java.lang.reflect.Parameter param : method.getParameters()) {
                        String name = param.getName().replace("_", "");
                        for (String f : forbidden) {
                            if (name.equalsIgnoreCase(f))
                                violations.add(type.getSimpleName() + "." + method.getName() + "." + param.getName());
                        }
                    }
                }
            }
        }
        assertTrue(violations.isEmpty(), "forbidden parameter names: " + violations);
    }

    @Test
    void noPublicTypeLeaksSecretsViaToString() throws Exception {
        java.nio.file.Path classes = coreClassesDir();
        assertTrue(java.nio.file.Files.isDirectory(classes), "payvouch-core classes not compiled");
        List<String> suspicious = new ArrayList<>();
        try (java.util.stream.Stream<java.nio.file.Path> paths = java.nio.file.Files.walk(classes)) {
            for (java.nio.file.Path p : paths.filter(f -> f.toString().endsWith(".class")).toList()) {
                String rel = classes.relativize(p).toString()
                        .replace('\\', '/').replace('/', '.').replace(".class", "");
                if (rel.contains("$")) continue;
                Class<?> type;
                try {
                    type = Class.forName(rel, false, getClass().getClassLoader());
                } catch (Throwable t) {
                    continue;
                }
                if (!java.lang.reflect.Modifier.isPublic(type.getModifiers())) continue;
                if (type == SecretString.class || type == Sensitive.class) continue;
                for (java.lang.reflect.Method method : type.getDeclaredMethods()) {
                    if (!java.lang.reflect.Modifier.isPublic(method.getModifiers())) continue;
                    if (method.getParameterCount() != 0) continue;
                    if (method.getReturnType() != String.class) continue;
                    String name = method.getName().toLowerCase(java.util.Locale.ROOT);
                    if (name.contains("secret") || name.contains("key") || name.contains("password")
                            || name.contains("token"))
                        suspicious.add(type.getSimpleName() + "." + method.getName());
                }
            }
        }
        assertTrue(suspicious.isEmpty(), "suspicious string accessors: " + suspicious);
    }
}
