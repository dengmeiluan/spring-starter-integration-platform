package io.github.dengmeiluan.infra.core;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Locale;

/**
 * 连接域旧摘要键（physicalSourceKey/connectionId 的底层摘要）的共享实现。
 *
 * <p>2026-09-09 第 75 轮：快照发布的 connection_source_key 列自 2.0.53 第八轮起
 * 存 canonical key（与 infra_resource_catalog 同键空间，供连接→资源 JOIN），而
 * reveal/copy 的「重启后快照兜底」路径（CONN-14）从快照行反序列化 SourceLocator
 * 时把 canonical key 当旧摘要键带回了 requireSource——两个键空间永不相等，
 * 缓存过期后一切 reveal/copy 必 400「连接定位信息无效」（产线 13:15 日志实证：
 * expected=旧摘要 d38ad3… actual=canonical 6ec88e…）。
 *
 * <p>修复口径：落库键不动（JOIN 不受影响），读侧 toLocator 用行五坐标重算旧
 * 摘要键恢复 SourceLocator 语义。摘要算法必须全仓单实现——resolver 与快照
 * store 共用本类，杜绝第二实现漂移。
 */
public final class InfrastructureSourceKeyDigest {

    private InfrastructureSourceKeyDigest() {
    }

    /** 与 2.0.x 以来 resolver 内 digest 完全同构：4 字节大端长度前缀 + UTF-8 内容。 */
    public static String digest(String... values) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            for (String value : values) {
                if (value == null) {
                    updateLength(digest, -1);
                    continue;
                }
                byte[] encoded = value.getBytes(StandardCharsets.UTF_8);
                updateLength(digest, encoded.length);
                digest.update(encoded);
            }
            StringBuilder hash = new StringBuilder();
            for (byte value : digest.digest()) {
                hash.append(String.format(Locale.ROOT, "%02x", value & 0xff));
            }
            return hash.toString();
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 unavailable");
        }
    }

    private static void updateLength(MessageDigest digest, int length) {
        digest.update((byte) (length >>> 24));
        digest.update((byte) (length >>> 16));
        digest.update((byte) (length >>> 8));
        digest.update((byte) length);
    }
}
