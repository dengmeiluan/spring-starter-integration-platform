package io.github.dengmeiluan.infra.export;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import io.github.dengmeiluan.infra.spi.InfrastructureCache;

import java.io.File;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 生产导出守卫（2026-11-24）：超管权限 + 来源网段 + 可选 RSA 机器签名。
 *
 * <p>三层判定都是 fail-closed：
 * <ul>
 *   <li>未开启 {@code infrastructure.connection-export.enabled} → {@link #REASON_DISABLED}；</li>
 *   <li>权限集没有 {@link ProductionExportProperties#PERMISSION} → {@link #REASON_NO_PERMISSION}；</li>
 *   <li>来源 IP 不在 {@code allowed-cidrs}（或表为空）→ {@link #REASON_IP_NOT_ALLOWED}；</li>
 *   <li>{@code require-signature=true} 且请求未带/带错签名 → {@link #REASON_SIGNATURE_REQUIRED}
 *       / {@link #REASON_SIGNATURE_INVALID}。</li>
 * </ul>
 *
 * <h3>RSA 方向（用户点名的「本机生成、给指定服务器公钥」）</h3>
 * 唯一安全的方向是<b>调用方持私钥、本机存公钥</b>。控制台的
 * {@code POST /connections/dbx-config/partners} 为指定服务器生成密钥对：
 * 私钥<b>一次性</b>返回给对方安装，本机只把公钥写进 {@code trusted-keys} 文件。
 * 对方签名串 = {@code METHOD\nPATH?QUERY\nTIMESTAMP\nNONCE\nsha256Hex(body)}，
 * 算法 SHA256withRSA。时间戳超容差、nonce 复用一律拒绝。
 */
public class ProductionExportGuard {

    public static final String HEADER_KEY = "X-Infra-Export-Key";
    public static final String HEADER_TIMESTAMP = "X-Infra-Export-Timestamp";
    public static final String HEADER_NONCE = "X-Infra-Export-Nonce";
    public static final String HEADER_SIGNATURE = "X-Infra-Export-Signature";

    public static final String REASON_OK = "OK";
    public static final String REASON_DISABLED = "PRODUCTION_EXPORT_DISABLED";
    public static final String REASON_NO_PERMISSION = "PRODUCTION_EXPORT_FORBIDDEN_PERMISSION";
    public static final String REASON_IP_NOT_ALLOWED = "PRODUCTION_EXPORT_FORBIDDEN_IP";
    public static final String REASON_SIGNATURE_REQUIRED = "PRODUCTION_EXPORT_SIGNATURE_REQUIRED";
    public static final String REASON_SIGNATURE_INVALID = "PRODUCTION_EXPORT_SIGNATURE_INVALID";

    private final ProductionExportProperties properties;
    private final InfrastructureCache cache;
    private final ObjectMapper objectMapper;
    /** 非 nonce 的签名重放窗口（进程内；多实例时另由共享 cache 兜一层）。 */
    private final ConcurrentHashMap<String, Long> seenNonces = new ConcurrentHashMap<String, Long>();
    private volatile PartnerKeys partnerKeys = new PartnerKeys(0L, Collections.<String, String>emptyMap());

    public ProductionExportGuard(ProductionExportProperties properties,
                                 InfrastructureCache cache,
                                 ObjectMapper objectMapper) {
        this.properties = properties;
        this.cache = cache;
        this.objectMapper = objectMapper;
    }

    // ── 判定 ────────────────────────────────────────────────────────────────

    public Decision evaluate(Set<String> permissions, String clientIp) {
        if (!properties.isEnabled()) {
            return new Decision(false, REASON_DISABLED);
        }
        if (permissions == null || !permissions.contains(ProductionExportProperties.PERMISSION)) {
            return new Decision(false, REASON_NO_PERMISSION);
        }
        if (!ipAllowed(clientIp)) {
            return new Decision(false, REASON_IP_NOT_ALLOWED);
        }
        return new Decision(true, REASON_OK);
    }

    /** 机器签名路径：三层之外再验签名（{@code require-signature=true} 时必须）。 */
    public Decision evaluateSigned(Set<String> permissions, String clientIp,
                                   Map<String, String> headers, String method,
                                   String pathAndQuery, byte[] body) {
        Decision base = evaluate(permissions, clientIp);
        if (!base.allowed) {
            return base;
        }
        if (!properties.isRequireSignature()) {
            // 签名不是必需时仍然允许「带了就验」——带错签名不能降级成匿名成功。
            if (!hasSignature(headers)) {
                return base;
            }
        } else if (!hasSignature(headers)) {
            return new Decision(false, REASON_SIGNATURE_REQUIRED);
        }
        String invalid = verifySignature(headers, method, pathAndQuery, body);
        return invalid == null ? base : new Decision(false, invalid);
    }

    private boolean hasSignature(Map<String, String> headers) {
        return headers != null && headers.get(HEADER_SIGNATURE) != null
                && headers.get(HEADER_KEY) != null;
    }

    /** 返回 null = 通过；否则返回原因码。 */
    String verifySignature(Map<String, String> headers, String method, String pathAndQuery, byte[] body) {
        String keyId = headers.get(HEADER_KEY);
        String timestamp = headers.get(HEADER_TIMESTAMP);
        String nonce = headers.get(HEADER_NONCE);
        String signature = headers.get(HEADER_SIGNATURE);
        if (isBlank(keyId) || isBlank(timestamp) || isBlank(nonce) || isBlank(signature)) {
            return REASON_SIGNATURE_REQUIRED;
        }
        String publicKey = trustedKeys().get(keyId);
        if (publicKey == null) {
            return REASON_SIGNATURE_INVALID;
        }
        long ts;
        try {
            ts = Long.parseLong(timestamp.trim());
        } catch (NumberFormatException ex) {
            return REASON_SIGNATURE_INVALID;
        }
        long skew = Math.abs(System.currentTimeMillis() / 1000L - ts);
        if (skew > Math.max(1, properties.getClockSkewSeconds())) {
            return REASON_SIGNATURE_INVALID;
        }
        if (nonce.length() < 8 || nonce.length() > 128) {
            return REASON_SIGNATURE_INVALID;
        }
        String nonceKey = "infra-export:nonce:" + keyId + ':' + nonce;
        if (replay(nonceKey)) {
            return REASON_SIGNATURE_INVALID;
        }
        String canonical = (method == null ? "GET" : method) + '\n'
                + (pathAndQuery == null ? "/" : pathAndQuery) + '\n'
                + timestamp.trim() + '\n' + nonce + '\n' + sha256Hex(body);
        try {
            PublicKey key = parsePublicKey(publicKey);
            Signature verifier = Signature.getInstance("SHA256withRSA");
            verifier.initVerify(key);
            verifier.update(canonical.getBytes(StandardCharsets.UTF_8));
            boolean ok = verifier.verify(Base64.getDecoder().decode(signature.trim()));
            return ok ? null : REASON_SIGNATURE_INVALID;
        } catch (Exception ex) {
            return REASON_SIGNATURE_INVALID;
        }
    }

    private boolean replay(String nonceKey) {
        long now = System.currentTimeMillis();
        long ttl = Math.max(1, properties.getNonceTtlSeconds()) * 1000L;
        // 先查共享 cache（多实例场景），再写进程内表；两侧都是「见过就拒」。
        if (cache != null) {
            try {
                if (cache.get(nonceKey) != null) {
                    return true;
                }
                cache.set(nonceKey, "1", Math.max(1, properties.getNonceTtlSeconds()));
            } catch (RuntimeException ignored) {
                // 缓存故障不阻断验签主链；进程内表仍是第二道闸。
            }
        }
        Long previous = seenNonces.putIfAbsent(nonceKey, now);
        if (previous != null && now - previous <= ttl) {
            return true;
        }
        if (previous != null) {
            seenNonces.put(nonceKey, now);
        }
        if (seenNonces.size() > 4096) {
            for (Map.Entry<String, Long> entry : seenNonces.entrySet()) {
                if (now - entry.getValue() > ttl) {
                    seenNonces.remove(entry.getKey(), entry.getValue());
                }
            }
        }
        return false;
    }

    // ── 网段 ────────────────────────────────────────────────────────────────

    public boolean ipAllowed(String clientIp) {
        if (isBlank(clientIp)) {
            return false;
        }
        for (String cidr : properties.getAllowedCidrs()) {
            if (cidrMatches(clientIp, cidr)) {
                return true;
            }
        }
        return false;
    }

    /** IPv4/IPv6 CIDR 或精确 IP；永不触发 DNS（先做字面量校验）。 */
    static boolean cidrMatches(String clientIp, String cidr) {
        if (isBlank(cidr)) {
            return false;
        }
        try {
            String spec = cidr.trim();
            int slash = spec.indexOf('/');
            String network = slash < 0 ? spec : spec.substring(0, slash);
            if (!isIpLiteral(network) || !isIpLiteral(clientIp)) {
                return false;
            }
            byte[] net = InetAddress.getByName(network).getAddress();
            byte[] client = InetAddress.getByName(clientIp.trim()).getAddress();
            if (net.length != client.length) {
                return false;
            }
            int prefix = slash < 0 ? net.length * 8 : Integer.parseInt(spec.substring(slash + 1));
            if (prefix < 0 || prefix > net.length * 8) {
                return false;
            }
            for (int i = 0; i < net.length && prefix > 0; i++) {
                int bits = Math.min(8, prefix);
                int mask = (0xFF << (8 - bits)) & 0xFF;
                if ((net[i] & mask) != (client[i] & mask)) {
                    return false;
                }
                prefix -= bits;
            }
            return true;
        } catch (Exception ex) {
            return false;
        }
    }

    /** 只接受字面量，避免把主机名送进 DNS。 */
    static boolean isIpLiteral(String value) {
        if (isBlank(value)) {
            return false;
        }
        String v = value.trim();
        if (v.indexOf(':') >= 0) {
            return v.matches("[0-9a-fA-F:.%]+");
        }
        return v.matches("\\d{1,3}(\\.\\d{1,3}){3}");
    }

    // ── 签发公钥（文件） ────────────────────────────────────────────────────

    /** 属性里的公钥 + partners 文件里的公钥（文件变更按 mtime 重载）。 */
    Map<String, String> trustedKeys() {
        Map<String, String> merged = new LinkedHashMap<String, String>(properties.getTrustedKeys());
        merged.putAll(partnerKeys().keys);
        return merged;
    }

    private PartnerKeys partnerKeys() {
        String path = partnerKeyFile();
        if (isBlank(path)) {
            return partnerKeys;
        }
        File file = new File(path);
        if (!file.isFile()) {
            return partnerKeys;
        }
        long modified = file.lastModified();
        if (partnerKeys.modified == modified) {
            return partnerKeys;
        }
        try {
            byte[] raw = Files.readAllBytes(file.toPath());
            Map<String, String> keys = raw.length == 0 ? Collections.<String, String>emptyMap()
                    : objectMapper.readValue(raw, new TypeReference<Map<String, String>>() { });
            partnerKeys = new PartnerKeys(modified, keys);
        } catch (Exception ex) {
            // 读失败按「没有额外公钥」处理，绝不因为文件坏了放宽。
            partnerKeys = new PartnerKeys(modified, Collections.<String, String>emptyMap());
        }
        return partnerKeys;
    }

    String partnerKeyFile() {
        String configured = properties.getPartnerKeyFile();
        if (!isBlank(configured)) {
            return configured;
        }
        return new File(new File(System.getProperty("user.home", "."), ".infra/connection-export"),
                "trusted-keys.json").getPath();
    }

    // ── 供控制器展示的状态 ──────────────────────────────────────────────────

    public Map<String, Object> requirements(Set<String> permissions, String clientIp) {
        Map<String, Object> map = new LinkedHashMap<String, Object>();
        map.put("enabled", properties.isEnabled());
        map.put("permission", ProductionExportProperties.PERMISSION);
        map.put("permissionGranted",
                permissions != null && permissions.contains(ProductionExportProperties.PERMISSION));
        map.put("ipAllowed", ipAllowed(clientIp));
        map.put("allowedCidrCount", properties.getAllowedCidrs().size());
        map.put("requireSignature", properties.isRequireSignature());
        map.put("trustedKeyCount", trustedKeys().size());
        map.put("ticketTtlSeconds", properties.getTicketTtlSeconds());
        map.put("allowMcpProductionExport", properties.isAllowMcpProductionExport());
        return map;
    }

    public ProductionExportProperties getProperties() {
        return properties;
    }

    // ── 小工具 ──────────────────────────────────────────────────────────────

    static String sha256Hex(byte[] body) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(body == null ? new byte[0] : body);
            StringBuilder sb = new StringBuilder(hash.length * 2);
            for (byte b : hash) {
                sb.append(Character.forDigit((b >> 4) & 0xF, 16));
                sb.append(Character.forDigit(b & 0xF, 16));
            }
            return sb.toString();
        } catch (Exception ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }

    static PublicKey parsePublicKey(String material) throws Exception {
        String normalized = material.trim()
                .replace("-----BEGIN PUBLIC KEY-----", "")
                .replace("-----END PUBLIC KEY-----", "")
                .replaceAll("\\s+", "");
        byte[] der = Base64.getDecoder().decode(normalized);
        return KeyFactory.getInstance("RSA").generatePublic(new X509EncodedKeySpec(der));
    }

    static boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }

    static String normalizeIp(String ip) {
        if (ip == null) {
            return null;
        }
        String v = ip.trim();
        int zone = v.indexOf('%');
        if (zone > 0) {
            v = v.substring(0, zone);
        }
        if ("0:0:0:0:0:0:0:1".equals(v)) {
            return "::1";
        }
        return v.toLowerCase(Locale.ROOT);
    }

    public static final class Decision {
        public final boolean allowed;
        public final String reason;

        Decision(boolean allowed, String reason) {
            this.allowed = allowed;
            this.reason = reason;
        }
    }

    private static final class PartnerKeys {
        final long modified;
        final Map<String, String> keys;

        PartnerKeys(long modified, Map<String, String> keys) {
            this.modified = modified;
            this.keys = keys;
        }
    }
}
