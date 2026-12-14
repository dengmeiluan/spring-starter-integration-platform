package io.github.dengmeiluan.infra.mcp.key;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.util.StringUtils;

import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;

/** AES-256-GCM MCP key cipher with v2 PBKDF2 keyring and v1 compatibility. */
public class McpSecretCipher {
    private static final Logger log = LoggerFactory.getLogger(McpSecretCipher.class);
    static final String VERSION_PREFIX = "v2:";
    static final String AAD = "infra-mcp-key";
    private static final String LEGACY_PREFIX = "v1:";
    private static final String TRANSFORMATION = "AES/GCM/NoPadding";
    private static final int SALT_BYTES = 16;
    private static final int IV_BYTES = 12;
    private static final int TAG_BITS = 128;
    private static final int PBKDF2_ITERATIONS = 600_000;
    private static final String DEFAULT_KEY_ID = "default";

    private final Map<String, String> keyring;
    private final String activeKeyId;
    private final boolean ephemeral;
    private final boolean v2Enabled;
    private final SecureRandom random = new SecureRandom();

    public McpSecretCipher(String configuredMasterKey) {
        this(configuredMasterKey, DEFAULT_KEY_ID, Map.of(), false);
    }

    public McpSecretCipher(String configuredMasterKey, String activeKeyId, Map<String, String> configuredKeyring) {
        this(configuredMasterKey, activeKeyId, configuredKeyring, true);
    }

    private McpSecretCipher(String configuredMasterKey, String activeKeyId,
                            Map<String, String> configuredKeyring, boolean v2Enabled) {
        Map<String, String> keys = new LinkedHashMap<>();
        if (configuredKeyring != null) {
            configuredKeyring.forEach((id, master) -> {
                if (id == null || !id.matches("[A-Za-z0-9._-]{1,64}") || !StringUtils.hasText(master)) {
                    throw new IllegalArgumentException("[Infrastructure] MCP keyring 的密钥 ID 或主密钥为空/非法");
                }
                keys.put(id, master);
            });
        }
        if (StringUtils.hasText(configuredMasterKey)) {
            keys.putIfAbsent(DEFAULT_KEY_ID, configuredMasterKey);
        }
        this.ephemeral = keys.isEmpty();
        if (ephemeral) {
            byte[] master = new byte[32];
            random.nextBytes(master);
            keys.put(DEFAULT_KEY_ID, Base64.getEncoder().encodeToString(master));
            Arrays.fill(master, (byte) 0);
            log.warn("[Infrastructure] 未配置 MCP key-encryption-key/keyring，使用进程内随机密钥，重启后旧密文无法解密");
        }
        this.activeKeyId = StringUtils.hasText(activeKeyId) ? activeKeyId : DEFAULT_KEY_ID;
        if (!keys.containsKey(this.activeKeyId)) {
            throw new IllegalArgumentException("[Infrastructure] MCP 当前密钥 ID 必须存在于 keyring");
        }
        this.keyring = Map.copyOf(keys);
        this.v2Enabled = v2Enabled;
    }

    public boolean isEphemeral() {
        return ephemeral;
    }

    public String encrypt(String plaintext) {
        if (plaintext == null) {
            return null;
        }
        try {
            if (!v2Enabled) {
                return encryptV1(plaintext, keyring.get(DEFAULT_KEY_ID));
            }
            byte[] salt = new byte[SALT_BYTES];
            byte[] iv = new byte[IV_BYTES];
            random.nextBytes(salt);
            random.nextBytes(iv);
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.ENCRYPT_MODE, deriveKey(keyring.get(activeKeyId), salt),
                    new GCMParameterSpec(TAG_BITS, iv));
            cipher.updateAAD(v2Aad(activeKeyId));
            byte[] ciphertext = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
            byte[] payload = new byte[SALT_BYTES + IV_BYTES + ciphertext.length];
            System.arraycopy(salt, 0, payload, 0, SALT_BYTES);
            System.arraycopy(iv, 0, payload, SALT_BYTES, IV_BYTES);
            System.arraycopy(ciphertext, 0, payload, SALT_BYTES + IV_BYTES, ciphertext.length);
            return VERSION_PREFIX + activeKeyId + ":" + Base64.getEncoder().encodeToString(payload);
        } catch (GeneralSecurityException ex) {
            log.warn("[Infrastructure] MCP key 加密失败，本 key 将无法回显，异常类型 {}", ex.getClass().getSimpleName());
            return null;
        }
    }

    private String encryptV1(String plaintext, String master) throws GeneralSecurityException {
        byte[] iv = new byte[IV_BYTES];
        random.nextBytes(iv);
        Cipher cipher = Cipher.getInstance(TRANSFORMATION);
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(master.getBytes(StandardCharsets.UTF_8));
        cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(digest, "AES"),
                new GCMParameterSpec(TAG_BITS, iv));
        cipher.updateAAD(AAD.getBytes(StandardCharsets.UTF_8));
        byte[] ciphertext = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
        byte[] payload = new byte[IV_BYTES + ciphertext.length];
        System.arraycopy(iv, 0, payload, 0, IV_BYTES);
        System.arraycopy(ciphertext, 0, payload, IV_BYTES, ciphertext.length);
        return LEGACY_PREFIX + Base64.getEncoder().encodeToString(payload);
    }

    public String decrypt(String stored) {
        if (!StringUtils.hasText(stored)) {
            return null;
        }
        try {
            if (stored.startsWith(LEGACY_PREFIX)) {
                byte[] payload = Base64.getDecoder().decode(stored.substring(LEGACY_PREFIX.length()));
                for (String master : keyring.values()) {
                    SecretKey key = new SecretKeySpec(MessageDigest.getInstance("SHA-256")
                            .digest(master.getBytes(StandardCharsets.UTF_8)), "AES");
                    try {
                        return decryptPayload(payload, 0, key, AAD.getBytes(StandardCharsets.UTF_8));
                    } catch (GeneralSecurityException ignored) {
                        // v1 未携带 keyId，保留的旧密钥逐一验证 GCM tag。
                    }
                }
                return null;
            }
            if (!stored.startsWith(VERSION_PREFIX)) {
                return null;
            }
            int separator = stored.indexOf(':', VERSION_PREFIX.length());
            if (separator < 0) {
                return null;
            }
            String keyId = stored.substring(VERSION_PREFIX.length(), separator);
            String master = keyring.get(keyId);
            if (master == null) {
                return null;
            }
            byte[] payload = Base64.getDecoder().decode(stored.substring(separator + 1));
            if (payload.length < SALT_BYTES + IV_BYTES + TAG_BITS / 8) {
                return null;
            }
            SecretKey key = deriveKey(master, Arrays.copyOf(payload, SALT_BYTES));
            return decryptPayload(payload, SALT_BYTES, key, v2Aad(keyId));
        } catch (GeneralSecurityException | IllegalArgumentException ex) {
            return null;
        }
    }

    private static SecretKey deriveKey(String master, byte[] salt) throws GeneralSecurityException {
        PBEKeySpec spec = new PBEKeySpec(master.toCharArray(), salt, PBKDF2_ITERATIONS, 256);
        byte[] derived = null;
        try {
            derived = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
            return new SecretKeySpec(Arrays.copyOf(derived, derived.length), "AES");
        } finally {
            spec.clearPassword();
            if (derived != null) {
                Arrays.fill(derived, (byte) 0);
            }
        }
    }

    private static byte[] v2Aad(String keyId) {
        return (AAD + ":v2:" + keyId).getBytes(StandardCharsets.UTF_8);
    }

    private static String decryptPayload(byte[] payload, int offset, SecretKey key, byte[] aad)
            throws GeneralSecurityException {
        if (payload.length < offset + IV_BYTES + TAG_BITS / 8) {
            throw new GeneralSecurityException("invalid payload");
        }
        Cipher cipher = Cipher.getInstance(TRANSFORMATION);
        cipher.init(Cipher.DECRYPT_MODE, key,
                new GCMParameterSpec(TAG_BITS, payload, offset, IV_BYTES));
        cipher.updateAAD(aad);
        return new String(cipher.doFinal(payload, offset + IV_BYTES, payload.length - offset - IV_BYTES),
                StandardCharsets.UTF_8);
    }
}
