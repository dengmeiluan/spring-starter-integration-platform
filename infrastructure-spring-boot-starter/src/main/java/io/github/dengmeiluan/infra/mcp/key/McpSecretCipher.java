package io.github.dengmeiluan.infra.mcp.key;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.util.StringUtils;

import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.io.UnsupportedEncodingException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;

/**
 * key 明文回显用的对称加密（AES-256-GCM）。
 *
 * <p>格式对齐 {@code .recon/mcp-alignment.md} §C.6：{@code v1:} + base64(iv‖ciphertext)，
 * 12 字节 IV、128 bit tag、AAD = {@code infra-mcp-key}。带 {@code v1:} 前缀不是洁癖：
 * 将来换算法/换 IV 长度时，旧密文能被**识别**出来并给出「该 key 无法回显，请轮换」而不是
 * 解出一串乱码再当成明文回显出去。
 *
 * <h3>主密钥优先级（本仓砍到两级）</h3>
 * <ol>
 *   <li>{@code infrastructure.mcp.key-encryption-key}（推荐：从密管/环境变量注入）；</li>
 *   <li>进程内 {@link SecureRandom} 随机（**必须 WARN**）。</li>
 * </ol>
 * 参考实现还有「宿主 token」「磁盘文件」两级回落；本仓刻意不要：把密钥落到工作目录里的
 * 文件是一种「看起来持久、实际权限靠人记」的方案，而这台机器上往往还有别的凭据文件——
 * 随机 + 显式告警比隐式写盘诚实。代价写在告警文案里：重启后旧密文不可解。
 *
 * <h3>绝不静默落明文</h3>
 * {@link #encrypt} 失败返回 {@code null}（service 会照常存哈希、只是 {@code secretSaved=false}，
 * 回显端点给 409）。绝不允许「加密失败就当明文存」——那等于把一次异常升级成永久泄漏。
 * {@link #decrypt} 同理返回 {@code null}，由控制器映射成 409 而不是 500：密文不可解是
 * **可预期**的运维状态（主密钥换了/没配），不是服务端 bug。
 */
public class McpSecretCipher {

    private static final Logger log = LoggerFactory.getLogger(McpSecretCipher.class);

    /** 密文版本前缀：换算法时必须换值，旧密文才不会被误读。 */
    static final String VERSION_PREFIX = "v1:";

    /** AAD 把密文绑到用途上：同一把主密钥派生出的其它用途密文无法互换。 */
    static final String AAD = "infra-mcp-key";

    private static final String TRANSFORMATION = "AES/GCM/NoPadding";
    private static final int IV_BYTES = 12;
    private static final int TAG_BITS = 128;

    private final SecretKey key;
    private final boolean ephemeral;
    private final SecureRandom random = new SecureRandom();

    /**
     * @param configuredMasterKey {@code infrastructure.mcp.key-encryption-key}；空 = 进程内随机
     */
    public McpSecretCipher(String configuredMasterKey) {
        if (StringUtils.hasText(configuredMasterKey)) {
            this.key = deriveKey(configuredMasterKey);
            this.ephemeral = false;
        } else {
            byte[] random = new byte[32];
            this.random.nextBytes(random);
            this.key = new SecretKeySpec(random, "AES");
            this.ephemeral = true;
            log.warn("[Infrastructure] 未配置 infrastructure.mcp.key-encryption-key，MCP key 回显改用"
                    + "进程内随机主密钥：**进程重启后已签发的 key 密文将无法解开**（取回明文会返回"
                    + " MCP_KEY_SECRET_UNREADABLE，需轮换重签）。生产请配置固定密钥（建议从环境变量/密管注入）。");
        }
    }

    /** 主密钥派生：SHA-256 把任意长度口令收敛成 32 字节 AES-256 密钥（不做口令拉伸，见类注释取舍）。 */
    private static SecretKey deriveKey(String masterKey) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] bytes = digest.digest(masterKey.getBytes("UTF-8"));
            return new SecretKeySpec(bytes, "AES");
        } catch (Exception ex) {
            throw new IllegalStateException("[Infrastructure] MCP key 主密钥派生失败：请检查 "
                    + "infrastructure.mcp.key-encryption-key 是否为合法字符串", ex);
        }
    }

    /** 随机主密钥（重启即失效）——供诊断与测试断言用。 */
    public boolean isEphemeral() {
        return ephemeral;
    }

    /** 加密：失败返回 null（调用方据此把 secretSaved 标 false），**绝不返回明文**。 */
    public String encrypt(String plaintext) {
        if (plaintext == null) {
            return null;
        }
        try {
            byte[] iv = new byte[IV_BYTES];
            random.nextBytes(iv);
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, iv));
            cipher.updateAAD(AAD.getBytes("UTF-8"));
            byte[] ciphertext = cipher.doFinal(plaintext.getBytes("UTF-8"));

            byte[] payload = new byte[iv.length + ciphertext.length];
            System.arraycopy(iv, 0, payload, 0, iv.length);
            System.arraycopy(ciphertext, 0, payload, iv.length, ciphertext.length);
            return VERSION_PREFIX + Base64.getEncoder().encodeToString(payload);
        } catch (Exception ex) {
            log.warn("[Infrastructure] MCP key 明文加密失败，本 key 将无法回显（不会落明文）：{}",
                    ex.getMessage());
            return null;
        }
    }

    /** 解密：不可解返回 null（调用方映射 409），不抛异常、不返回乱码。 */
    public String decrypt(String stored) {
        if (stored == null || stored.isEmpty()) {
            return null;
        }
        if (!stored.startsWith(VERSION_PREFIX)) {
            // 未知版本：宁可报不可解，也不猜格式（猜错就是回显乱码）
            log.warn("[Infrastructure] MCP key 密文版本未知（期望 {} 前缀），按不可解处理：{}",
                    VERSION_PREFIX, preview(stored));
            return null;
        }
        try {
            byte[] payload = Base64.getDecoder().decode(stored.substring(VERSION_PREFIX.length()));
            if (payload.length <= IV_BYTES) {
                return null;
            }
            byte[] iv = new byte[IV_BYTES];
            System.arraycopy(payload, 0, iv, 0, IV_BYTES);
            byte[] ciphertext = new byte[payload.length - IV_BYTES];
            System.arraycopy(payload, IV_BYTES, ciphertext, 0, ciphertext.length);

            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, iv));
            cipher.updateAAD(AAD.getBytes("UTF-8"));
            return new String(cipher.doFinal(ciphertext), "UTF-8");
        } catch (UnsupportedEncodingException ex) {
            return null;
        } catch (Exception ex) {
            // GCM tag 不匹配 / base64 损坏 / 主密钥不同：统一归「不可解」
            log.warn("[Infrastructure] MCP key 密文解密失败（按不可解处理，请核对 "
                    + "infrastructure.mcp.key-encryption-key 是否与签发时一致）：{}", ex.getMessage());
            return null;
        }
    }

    private static String preview(String stored) {
        return stored.length() <= 8 ? "***" : stored.substring(0, 8) + "...";
    }
}
