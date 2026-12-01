package dev.payvouch.storage.postgres;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.payvouch.core.crypto.CryptoProvider;
import dev.payvouch.core.crypto.KeyVersion;
import dev.payvouch.core.crypto.ProtectedObject;
import dev.payvouch.providers.CloudKmsCryptoProvider;
import dev.payvouch.providers.FakeKmsClient;
import dev.payvouch.providers.SoftwareCryptoProvider;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CompletionException;
import org.junit.jupiter.api.Test;

/** T-P3.2-S1-U/I/S: key and crypto providers. */
class CryptoProviderTest {

    @Test
    void softwareProviderSignVerifyRoundtrip() {
        SoftwareCryptoProvider provider = new SoftwareCryptoProvider();
        byte[] data = "hello".getBytes(StandardCharsets.UTF_8);
        CryptoProvider.SignatureResult sig = provider.sign(data).join();
        assertTrue(provider.verify(data, sig.signature(), sig.keyId(), sig.keyVersion()).join());
        assertFalse(provider.verify("tampered".getBytes(StandardCharsets.UTF_8),
                sig.signature(), sig.keyId(), sig.keyVersion()).join());
    }

    @Test
    void softwareProviderEncryptDecryptRoundtrip() {
        SoftwareCryptoProvider provider = new SoftwareCryptoProvider();
        byte[] data = "secret".getBytes(StandardCharsets.UTF_8);
        ProtectedObject obj = provider.encrypt(data).join();
        assertEquals("test-key", obj.id());
        assertEquals(1, obj.keyVersion());
        byte[] decrypted = provider.decrypt(obj).join();
        assertArrayEquals(data, decrypted);
    }

    @Test
    void rotationAndRevocationPass() {
        SoftwareCryptoProvider provider = new SoftwareCryptoProvider();
        byte[] data = "rotate me".getBytes(StandardCharsets.UTF_8);
        CryptoProvider.SignatureResult sig1 = provider.sign(data).join();

        // Rotate.
        KeyVersion newKey = provider.rotate().join();
        assertEquals(2, newKey.version());
        assertEquals("ACTIVE", newKey.state());

        // Old version still verifies (retired, not revoked).
        assertTrue(provider.verify(data, sig1.signature(), sig1.keyId(), sig1.keyVersion()).join());

        // New version signs.
        CryptoProvider.SignatureResult sig2 = provider.sign(data).join();
        assertEquals(2, sig2.keyVersion());
        assertTrue(provider.verify(data, sig2.signature(), sig2.keyId(), sig2.keyVersion()).join());

        // Revoke old version: no longer verifies.
        provider.revoke(sig1.keyId(), sig1.keyVersion()).join();
        assertFalse(provider.verify(data, sig1.signature(), sig1.keyId(), sig1.keyVersion()).join());

        // List keys shows states.
        List<KeyVersion> keys = provider.listKeys().join();
        assertTrue(keys.stream().anyMatch(k -> k.version() == 1 && k.state().equals("REVOKED")));
        assertTrue(keys.stream().anyMatch(k -> k.version() == 2 && k.state().equals("ACTIVE")));
    }

    @Test
    void keyIdAndVersionOnProtectedObjects() {
        SoftwareCryptoProvider provider = new SoftwareCryptoProvider("my-key");
        ProtectedObject obj = provider.encrypt("x".getBytes(StandardCharsets.UTF_8)).join();
        assertEquals("my-key", obj.id());
        assertEquals(1, obj.keyVersion());
    }

    @Test
    void cloudKmsProviderRoundtrip() {
        FakeKmsClient client = new FakeKmsClient();
        CloudKmsCryptoProvider provider = new CloudKmsCryptoProvider(client, "kms-key");
        byte[] data = "kms data".getBytes(StandardCharsets.UTF_8);
        CryptoProvider.SignatureResult sig = provider.sign(data).join();
        assertEquals("kms-key", sig.keyId());
        assertTrue(provider.verify(data, sig.signature(), sig.keyId(), sig.keyVersion()).join());

        ProtectedObject obj = provider.encrypt(data).join();
        byte[] decrypted = provider.decrypt(obj).join();
        assertArrayEquals(data, decrypted);
    }

    @Test
    void cloudKmsOutageThrowsNotSilent() {
        FakeKmsClient client = new FakeKmsClient();
        client.setOutage(true);
        CloudKmsCryptoProvider provider = new CloudKmsCryptoProvider(client, "kms-key");
        assertThrows(IllegalStateException.class,
                () -> provider.sign("x".getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void cloudKmsRotation() {
        FakeKmsClient client = new FakeKmsClient();
        CloudKmsCryptoProvider provider = new CloudKmsCryptoProvider(client, "kms-key");
        KeyVersion key1 = provider.rotate().join();
        KeyVersion key2 = provider.rotate().join();
        assertEquals(2, key1.version());
        assertEquals(3, key2.version());
    }
}
