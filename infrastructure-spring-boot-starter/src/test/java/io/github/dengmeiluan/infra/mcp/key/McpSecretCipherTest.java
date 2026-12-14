package io.github.dengmeiluan.infra.mcp.key;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;

/**
 * 加密语义（.recon/mcp-alignment.md §C.6）：{@code v1:} + base64(iv‖ct)、AES-256-GCM、
 * 12B IV、128bit tag、AAD 绑定用途；**加密失败返回 null，绝不静默落明文**。
 */
class McpSecretCipherTest {

    private static final String SECRET = "infra_mcp_abcdefghijklmnopqrstuvwx";

    @Test
    void roundTripReturnsOriginalPlaintext() {
        McpSecretCipher cipher = new McpSecretCipher("fixed-master-key");
        String stored = cipher.encrypt(SECRET);
        assertNotNull(stored);
        assertTrue(stored.startsWith("v1:"), "密文必须带版本前缀：换算法后旧密文才可被识别");
        assertFalse(stored.contains(SECRET), "密文里不得出现明文");
        assertEquals(SECRET, cipher.decrypt(stored));
    }

    @Test
    void sameCiphertextNeverRepeatsBecauseIvIsRandom() {
        McpSecretCipher cipher = new McpSecretCipher("fixed-master-key");
        String first = cipher.encrypt(SECRET);
        String second = cipher.encrypt(SECRET);
        assertFalse(first.equals(second), "GCM 每次随机 IV：同明文两次加密必须不同");
        assertEquals(SECRET, cipher.decrypt(first));
        assertEquals(SECRET, cipher.decrypt(second));
    }

    @Test
    void corruptedCiphertextDecryptsToNullNotGarbage() {
        McpSecretCipher cipher = new McpSecretCipher("fixed-master-key");
        String stored = cipher.encrypt(SECRET);
        // 篡改最后一个字符：GCM tag 校验必须失败
        char last = stored.charAt(stored.length() - 1);
        String corrupted = stored.substring(0, stored.length() - 1) + (last == 'A' ? 'B' : 'A');
        assertNull(cipher.decrypt(corrupted), "损坏密文必须返回 null（→ 409），不得返回乱码");

        assertNull(cipher.decrypt("v1:!!!"), "非法 base64 必须返回 null");
        assertNull(cipher.decrypt("v1:AAAA"), "过短载荷必须返回 null");
        assertNull(cipher.decrypt("v2:whatever"), "未知版本必须返回 null");
        assertNull(cipher.decrypt(null));
        assertNull(cipher.decrypt(""));
    }

    @Test
    void differentMasterKeyCannotDecrypt() {
        String stored = new McpSecretCipher("master-key-a").encrypt(SECRET);
        assertNull(new McpSecretCipher("master-key-b").decrypt(stored),
                "换主密钥后旧密文不可解——这正是取回端点返回 409 的常见原因");
    }

    @Test
    void ephemeralKeyIsFlaggedAndStillRoundTripsWithinTheProcess() {
        McpSecretCipher cipher = new McpSecretCipher(null);
        assertTrue(cipher.isEphemeral(), "未配置主密钥时必须标记为进程内随机（并已 WARN）");
        String stored = cipher.encrypt(SECRET);
        assertEquals(SECRET, cipher.decrypt(stored), "同一进程内随机主密钥仍可解");
        // 另一个实例（模拟重启）= 另一把随机密钥 → 解不开，与 WARN 文案一致
        assertNull(new McpSecretCipher(null).decrypt(stored));
    }

    @Test
    void blankMasterKeyFallsBackToEphemeral() {
        assertTrue(new McpSecretCipher("   ").isEphemeral(), "空白主密钥等同未配置");
        assertFalse(new McpSecretCipher("real-key").isEphemeral());
    }

    @Test
    void v2KeyringSupportsRotationAndRetainsOldDecryptKey() {
        McpSecretCipher oldCipher = new McpSecretCipher("old-master");
        String legacy = oldCipher.encrypt(SECRET);
        McpSecretCipher rotated = new McpSecretCipher("new-master", "new", Map.of(
                "new", "new-master", "default", "old-master"));
        String current = rotated.encrypt(SECRET);
        assertTrue(current.startsWith("v2:new:"));
        assertEquals(SECRET, rotated.decrypt(current));
        assertEquals(SECRET, rotated.decrypt(legacy));
        assertNull(new McpSecretCipher("new-master", "new", Map.of("new", "new-master")).decrypt(legacy));
    }
}
