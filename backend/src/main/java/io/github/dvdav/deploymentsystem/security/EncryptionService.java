package io.github.dvdav.deploymentsystem.security;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

@Service
public class EncryptionService {
    private final SecureRandom random = new SecureRandom();
    private final Map<String, SecretKey> keys = new HashMap<>();
    private String activeKeyId;

    public EncryptionService(@Value("${DS_ENCRYPTION_KEYS_FILE:}") String file) {
        try {
            if (file.isBlank()) {
                return;
            }
            var options = new LoaderOptions();
            options.setAllowDuplicateKeys(false);
            options.setCodePointLimit(64 * 1024);
            try (var input = Files.newInputStream(Path.of(file))) {
                if (new Yaml(new SafeConstructor(options)).load(input) instanceof Map<?, ?> config) {
                    if (config.get("active-key-id") instanceof String id) {
                        activeKeyId = id;
                    }
                    if (config.get("keys") instanceof Map<?, ?> entries) {
                        entries.forEach(this::loadKey);
                    }
                }
            }
        } catch (IOException | RuntimeException ignored) {
            keys.clear();
        }
    }

    private void loadKey(Object id, Object value) {
        try {
            if (id instanceof String keyId && keyId.matches("[A-Za-z0-9._-]{1,80}") && value instanceof String encoded) {
                byte[] key = Base64.getDecoder().decode(encoded);
                try {
                    if (key.length == 32) {
                        keys.put(keyId, new SecretKeySpec(key, "AES"));
                    }
                } finally {
                    java.util.Arrays.fill(key, (byte) 0);
                }
            }
        } catch (IllegalArgumentException ignored) {
            // An invalid entry must not make unrelated historical keys unavailable.
        }
    }

    public static byte[] credentialContext(String table, UUID id) {
        return (table + ":" + id).getBytes(StandardCharsets.US_ASCII);
    }

    public String requireActiveKey() {
        if (activeKeyId == null || !keys.containsKey(activeKeyId)) {
            throw new Unavailable();
        }
        return activeKeyId;
    }

    public Payload encrypt(byte[] plaintext, byte[] context) {
        try {
            String id = requireActiveKey();
            byte[] nonce = new byte[12];
            random.nextBytes(nonce);
            return new Payload(id, nonce, cipher(Cipher.ENCRYPT_MODE, id, nonce, context).doFinal(plaintext));
        } catch (GeneralSecurityException e) {
            throw new Unavailable();
        }
    }

    public byte[] decrypt(Payload payload, byte[] context) {
        try {
            return cipher(Cipher.DECRYPT_MODE, payload.keyId(), payload.nonce(), context).doFinal(payload.ciphertext());
        } catch (GeneralSecurityException e) {
            throw new Unavailable();
        }
    }

    private Cipher cipher(int mode, String keyId, byte[] nonce, byte[] context) throws GeneralSecurityException {
        SecretKey key = keys.get(keyId);
        if (key == null || nonce.length != 12) {
            throw new Unavailable();
        }
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(mode, key, new GCMParameterSpec(128, nonce));
        cipher.updateAAD(context);
        return cipher;
    }

    public record Payload(String keyId, byte[] nonce, byte[] ciphertext) {}

    public static final class Unavailable extends RuntimeException {
        public Unavailable() {
            super("Credential encryption or decryption is unavailable.");
        }
    }
}
