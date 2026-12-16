package io.github.dengmeiluan.infra.export;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import io.github.dengmeiluan.infra.security.IpAllowlistMatcher;
import io.github.dengmeiluan.infra.security.TrustedClientIpResolver;
import io.github.dengmeiluan.infra.spi.InfrastructureCache;

import java.io.File;
import jakarta.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.spec.MGF1ParameterSpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.OAEPParameterSpec;
import javax.crypto.spec.PSource;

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

    public static final String ENVELOPE_ALGORITHM = "RSA-OAEP-256+AES-256-GCM";

    private final ProductionExportProperties properties;
    private final InfrastructureCache cache;
    private final ObjectMapper objectMapper;
    private final SecureRandom secureRandom = new SecureRandom();
    /** 非 nonce 的签名重放窗口（进程内；多实例时另由共享 cache 兜一层）。 */
    private final ConcurrentHashMap<String, Long> seenNonces = new ConcurrentHashMap<String, Long>();
    private volatile PartnerKeys partnerKeys = new PartnerKeys(-1L, Collections.<String, String>emptyMap());
    private volatile List<String> cachedCidrsSnapshot;
    private volatile IpAllowlistMatcher cachedAllowlistMatcher = IpAllowlistMatcher.empty();
    private volatile boolean cachedTrustForwardedFor;
    private volatile List<String> cachedTrustedProxiesSnapshot;
    private volatile TrustedClientIpResolver cachedClientIpResolver = TrustedClientIpResolver.directOnly();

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
        long ttlSeconds = Math.max(1L, properties.getNonceTtlSeconds());
        long ttl = ttlSeconds * 1000L;
        // 优先走共享 cache 的原子 putIfAbsent（SETNX + TTL），彻底消除多实例并发重放窗口
        if (cache != null) {
            try {
                if (!cache.putIfAbsent(nonceKey, "1", ttlSeconds)) {
                    return true;
                }
            } catch (RuntimeException ignored) {
                // 缓存故障不阻断验签主链；进程内原子表仍是第二道闸。
            }
        }
        // 进程内原子占位（putIfAbsent + 过期 CAS replace），消除同实例并发重放窗口
        while (true) {
            Long previous = seenNonces.putIfAbsent(nonceKey, Long.valueOf(now));
            if (previous == null) {
                break;
            }
            if (now - previous.longValue() <= ttl) {
                return true;
            }
            if (seenNonces.replace(nonceKey, previous, Long.valueOf(now))) {
                break;
            }
        }
        if (seenNonces.size() > 4096) {
            for (Map.Entry<String, Long> entry : seenNonces.entrySet()) {
                if (now - entry.getValue().longValue() > ttl) {
                    seenNonces.remove(entry.getKey(), entry.getValue());
                }
            }
        }
        return false;
    }

    // ── 网段与抗伪造来源 IP 解析 ────────────────────────────────────────────

    public TrustedClientIpResolver.ResolvedClientIp resolveClientIp(HttpServletRequest request) {
        return clientIpResolver().resolve(request);
    }

    public boolean isIpAllowed(String clientIp) {
        return ipAllowed(clientIp);
    }

    public boolean isIpAllowlistEnforced() {
        if (properties == null) {
            return false;
        }
        if (properties.isEnabled()) {
            return true;
        }
        List<String> cidrs = properties.getAllowedCidrs();
        return cidrs != null && !cidrs.isEmpty();
    }

    public boolean isSpoofSuspected(TrustedClientIpResolver.ResolvedClientIp resolved) {
        return resolved != null && resolved.isSpoofSuspected(allowlistMatcher());
    }

    public boolean ipAllowed(String clientIp) {
        if (isBlank(clientIp)) {
            return false;
        }
        return allowlistMatcher().matches(clientIp);
    }

    /** IPv4/IPv6 CIDR 或精确 IP；统一委托 {@link IpAllowlistMatcher}（零 DNS 阻塞）。 */
    static boolean cidrMatches(String clientIp, String cidr) {
        if (isBlank(clientIp) || isBlank(cidr)) {
            return false;
        }
        return IpAllowlistMatcher.of(Collections.singletonList(cidr)).matches(clientIp);
    }

    private IpAllowlistMatcher allowlistMatcher() {
        List<String> raw = properties == null ? null : properties.getAllowedCidrs();
        if (raw == null || raw.isEmpty()) {
            return IpAllowlistMatcher.empty();
        }
        List<String> current = new ArrayList<String>(raw);
        List<String> prev = this.cachedCidrsSnapshot;
        if (prev != null && prev.equals(current)) {
            return this.cachedAllowlistMatcher;
        }
        IpAllowlistMatcher built = IpAllowlistMatcher.of(current);
        this.cachedAllowlistMatcher = built;
        this.cachedCidrsSnapshot = current;
        return built;
    }

    private TrustedClientIpResolver clientIpResolver() {
        if (properties == null || !properties.isTrustForwardedFor()) {
            return TrustedClientIpResolver.directOnly();
        }
        List<String> raw = properties.getTrustedProxies();
        List<String> current = raw == null
                ? Collections.<String>emptyList() : new ArrayList<String>(raw);
        List<String> prev = this.cachedTrustedProxiesSnapshot;
        if (this.cachedTrustForwardedFor && prev != null && prev.equals(current)) {
            return this.cachedClientIpResolver;
        }
        TrustedClientIpResolver built = new TrustedClientIpResolver(current);
        this.cachedClientIpResolver = built;
        this.cachedTrustedProxiesSnapshot = current;
        this.cachedTrustForwardedFor = true;
        return built;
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
            if (partnerKeys.modified != -1L || !partnerKeys.keys.isEmpty()) {
                partnerKeys = new PartnerKeys(-1L, Collections.<String, String>emptyMap());
            }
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
            partnerKeys = new PartnerKeys(modified, keys == null ? Collections.<String, String>emptyMap() : keys);
        } catch (Exception ex) {
            // 读失败按「没有额外公钥」处理，绝不因为文件坏了放宽。
            partnerKeys = new PartnerKeys(modified, Collections.<String, String>emptyMap());
        }
        return partnerKeys;
    }

    /** 立即失效内存中的伙伴公钥缓存（签发/吊销落盘后由控制器调用，消除同秒 mtime 延迟）。 */
    public void invalidatePartnerKeyCache() {
        partnerKeys = new PartnerKeys(-1L, Collections.<String, String>emptyMap());
    }

    /** 检查指定 partner keyId 是否已登记公钥（用于在消费一次性 OAuth 票据前校验目标公钥存在）。 */
    public boolean hasTrustedPartnerKey(String keyId) {
        if (isBlank(keyId)) {
            return false;
        }
        return !isBlank(trustedKeys().get(keyId.trim()));
    }

    /**
     * 列出已登记的机器公钥摘要（名称 + SHA-256 指纹 + 来源），永不返回私钥。
     */
    public List<Map<String, Object>> listPartnerFingerprints() {
        Map<String, String> configKeys = properties.getTrustedKeys();
        Map<String, String> fileKeys = partnerKeys().keys;
        Map<String, Map<String, Object>> ordered = new LinkedHashMap<String, Map<String, Object>>();
        for (Map.Entry<String, String> entry : configKeys.entrySet()) {
            ordered.put(entry.getKey(), partnerEntry(entry.getKey(), entry.getValue(), "config", false));
        }
        for (Map.Entry<String, String> entry : fileKeys.entrySet()) {
            ordered.put(entry.getKey(), partnerEntry(entry.getKey(), entry.getValue(), "partner-file", true));
        }
        return new ArrayList<Map<String, Object>>(ordered.values());
    }

    private static Map<String, Object> partnerEntry(
            String name, String publicKeyMaterial, String source, boolean revocable) {
        Map<String, Object> item = new LinkedHashMap<String, Object>();
        item.put("name", name);
        item.put("publicKeyFingerprint", fingerprintOf(publicKeyMaterial));
        item.put("source", source);
        item.put("revocable", revocable);
        return item;
    }

    static String fingerprintOf(String publicKeyMaterial) {
        if (isBlank(publicKeyMaterial)) {
            return "";
        }
        try {
            PublicKey key = parsePublicKey(publicKeyMaterial);
            return sha256Hex(key.getEncoded()).substring(0, 16);
        } catch (Exception ex) {
            return sha256Hex(publicKeyMaterial.trim().getBytes(StandardCharsets.UTF_8)).substring(0, 16);
        }
    }

    /**
     * 使用指定授权机器已登记的 RSA 公钥执行混合信封加密（RSA-OAEP-SHA256 + AES-256-GCM）：
     * 载荷明文仅持有对应私钥的授权机器可解，杜绝传输/落盘明文外泄。
     *
     * @throws PartnerKeyNotFoundException 当 {@code keyId} 未登记时 fail-closed 拒绝
     */
    public Map<String, Object> encryptForPartner(String keyId, byte[] plaintext) {
        if (isBlank(keyId)) {
            throw new PartnerKeyNotFoundException("encryptForKeyId 不能为空");
        }
        String normalizedKeyId = keyId.trim();
        String publicKeyMaterial = trustedKeys().get(normalizedKeyId);
        if (isBlank(publicKeyMaterial)) {
            throw new PartnerKeyNotFoundException("未找到已登记的机器公钥：" + normalizedKeyId);
        }
        byte[] aesKeyBytes = null;
        try {
            PublicKey publicKey = parsePublicKey(publicKeyMaterial);

            KeyGenerator keyGen = KeyGenerator.getInstance("AES");
            keyGen.init(256, secureRandom);
            SecretKey aesKey = keyGen.generateKey();
            aesKeyBytes = aesKey.getEncoded();

            byte[] iv = new byte[12];
            secureRandom.nextBytes(iv);

            Cipher aesCipher = Cipher.getInstance("AES/GCM/NoPadding");
            aesCipher.init(Cipher.ENCRYPT_MODE, aesKey, new GCMParameterSpec(128, iv));
            byte[] ciphertext = aesCipher.doFinal(plaintext == null ? new byte[0] : plaintext);

            Cipher rsaCipher = Cipher.getInstance("RSA/ECB/OAEPPadding");
            OAEPParameterSpec oaepParams = new OAEPParameterSpec(
                    "SHA-256", "MGF1", MGF1ParameterSpec.SHA256, PSource.PSpecified.DEFAULT);
            rsaCipher.init(Cipher.ENCRYPT_MODE, publicKey, oaepParams);
            byte[] encryptedKey = rsaCipher.doFinal(aesKeyBytes);

            Map<String, Object> envelope = new LinkedHashMap<String, Object>();
            envelope.put("encrypted", Boolean.TRUE);
            envelope.put("algorithm", ENVELOPE_ALGORITHM);
            envelope.put("keyId", normalizedKeyId);
            envelope.put("encryptedKeyBase64", Base64.getEncoder().encodeToString(encryptedKey));
            envelope.put("ivBase64", Base64.getEncoder().encodeToString(iv));
            envelope.put("ciphertextBase64", Base64.getEncoder().encodeToString(ciphertext));
            return envelope;
        } catch (PartnerKeyNotFoundException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new IllegalStateException("信封加密失败：" + ex.getClass().getSimpleName(), ex);
        } finally {
            if (aesKeyBytes != null) {
                Arrays.fill(aesKeyBytes, (byte) 0);
            }
        }
    }

    public static final class PartnerKeyNotFoundException extends RuntimeException {
        public PartnerKeyNotFoundException(String message) {
            super(message);
        }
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
        Map<String, String> keys = trustedKeys();
        Map<String, Object> map = new LinkedHashMap<String, Object>();
        map.put("enabled", properties.isEnabled());
        map.put("permission", ProductionExportProperties.PERMISSION);
        map.put("permissionGranted",
                permissions != null && permissions.contains(ProductionExportProperties.PERMISSION));
        map.put("ipAllowed", !isIpAllowlistEnforced() || ipAllowed(clientIp));
        map.put("clientIp", maskClientIp(clientIp));
        map.put("allowedCidrCount", properties.getAllowedCidrs().size());
        map.put("requireSignature", properties.isRequireSignature());
        map.put("trustedKeyCount", keys.size());
        map.put("ticketTtlSeconds", properties.getTicketTtlSeconds());
        map.put("allowMcpProductionExport", properties.isAllowMcpProductionExport());
        map.put("availableFlows", availableFlows(keys.size()));
        return map;
    }

    private List<String> availableFlows(int trustedKeyCount) {
        List<String> flows = new ArrayList<String>(4);
        flows.add("non-production");
        if (properties.isEnabled()) {
            if (!properties.isRequireSignature()) {
                flows.add("oauth-ticket");
            }
            if (properties.isRequireSignature() || trustedKeyCount > 0) {
                flows.add("rsa-signature");
            }
            if (properties.isAllowMcpProductionExport()) {
                flows.add("mcp-ticket");
            }
        }
        return flows;
    }

    /** 脱敏展示来源 IP：IPv4 仅保留前两段（a.b.*.*），IPv6 保留前两段（环回 ::1 保持原样）。 */
    static String maskClientIp(String clientIp) {
        String normalized = normalizeIp(clientIp);
        if (isBlank(normalized)) {
            return null;
        }
        if ("::1".equals(normalized) || "127.0.0.1".equals(normalized)) {
            return normalized;
        }
        if (normalized.indexOf(':') >= 0) {
            String[] segments = normalized.split(":", -1);
            if (segments.length >= 2) {
                String p0 = segments[0].isEmpty() ? "0" : segments[0];
                String p1 = segments[1].isEmpty() ? "0" : segments[1];
                return p0 + ":" + p1 + ":*:*";
            }
            return "*:*:*:*";
        }
        String[] octets = normalized.split("\\.");
        if (octets.length == 4) {
            return octets[0] + "." + octets[1] + ".*.*";
        }
        return "***";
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
        String literal = IpAllowlistMatcher.normalizeLiteralIp(ip);
        if (literal != null) {
            return literal;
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
