package io.github.dvdav.deploymentsystem.security;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.*;

class EncryptionServiceTest {
    @TempDir Path temp;

    @Test
    void encryptsWithFreshNoncesAndAuthenticatesPayloadAndContext() throws Exception {
        Path config = file("old", "old: " + key(1));
        var encryption = new EncryptionService(config.toString());
        byte[] raw = "test-user:test-passcode".getBytes(StandardCharsets.UTF_8);
        byte[] context = {1, 2};
        var a = encryption.encrypt(raw, context);
        var b = encryption.encrypt(raw, context);
        assertThat(a.nonce()).hasSize(12).isNotEqualTo(b.nonce());
        assertThat(a.ciphertext()).hasSize(raw.length + 16).isNotEqualTo(b.ciphertext());
        assertThat(encryption.decrypt(a, context)).isEqualTo(raw);
        assertThatThrownBy(() -> encryption.decrypt(a, new byte[]{2, 1})).isInstanceOf(EncryptionService.Unavailable.class);
        a.ciphertext()[a.ciphertext().length - 1] ^= 1;
        assertThatThrownBy(() -> encryption.decrypt(a, context)).isInstanceOf(EncryptionService.Unavailable.class);
    }

    @Test
    void keepsHistoricalKeysUsableEvenWhenActiveKeyIsInvalid() throws Exception {
        byte[] plaintext = {3, 5};
        byte[] context = {7};
        var initial = new EncryptionService(file("old", "old: " + key(1)).toString());
        var previous = initial.encrypt(plaintext, context);

        var rotating = new EncryptionService(file("new", "old: " + key(1) + "\n  new: " + key(2)).toString());
        assertThat(rotating.encrypt(plaintext, context).keyId()).isEqualTo("new");
        assertThat(rotating.decrypt(previous, context)).isEqualTo(plaintext);

        var brokenActive = new EncryptionService(file("new", "old: " + key(1) + "\n  new: invalid").toString());
        assertThat(brokenActive.decrypt(previous, context)).isEqualTo(plaintext);
        assertThatThrownBy(() -> brokenActive.encrypt(plaintext, context)).isInstanceOf(EncryptionService.Unavailable.class);

        var wrongHistorical = new EncryptionService(file("old", "old: " + key(2)).toString());
        assertThatThrownBy(() -> wrongHistorical.decrypt(previous, context)).isInstanceOf(EncryptionService.Unavailable.class);
        assertThatThrownBy(() -> new EncryptionService("").decrypt(previous, context)).isInstanceOf(EncryptionService.Unavailable.class);
    }

    private Path file(String active, String entries) throws Exception {
        return Files.writeString(temp.resolve("keys.yaml"), "active-key-id: " + active + "\nkeys:\n  " + entries + "\n");
    }

    private static String key(int seed) {
        byte[] key = new byte[32];
        java.util.Arrays.fill(key, (byte) seed);
        return Base64.getEncoder().encodeToString(key);
    }
}
