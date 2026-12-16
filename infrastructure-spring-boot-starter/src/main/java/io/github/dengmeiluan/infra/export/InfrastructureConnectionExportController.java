package io.github.dengmeiluan.infra.export;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import io.github.dengmeiluan.infra.audit.BridgingInfrastructureAuditLogger;
import io.github.dengmeiluan.infra.audit.InfraSecurityAuditRecord;
import io.github.dengmeiluan.infra.audit.InfraSecurityAuditService;
import io.github.dengmeiluan.infra.common.Result;
import io.github.dengmeiluan.infra.security.TrustedClientIpResolver;
import io.github.dengmeiluan.infra.spi.InfraAuditEvent;
import io.github.dengmeiluan.infra.spi.InfraUser;
import io.github.dengmeiluan.infra.spi.InfrastructureAuditLogger;
import io.github.dengmeiluan.infra.spi.InfrastructureSecurityContext;

import java.io.File;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PublicKey;
import java.security.interfaces.RSAPublicKey;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * DBX 生产导出授权面（2026-11-24；2026-12-07 补齐 partner 生命周期、原子落盘与全链审计）。
 *
 * <p>端点职责：
 * <ul>
 *   <li>OAuth 授权码流程：查状态（{@code GET /authorization}）→ 取 code（{@code POST /authorize}）→
 *       换 token（{@code POST /token}）；</li>
 *   <li>授权机器公钥生命周期：查询（{@code GET /partners}）→ 签发（{@code POST /partners}，私钥仅返回一次）→
 *       吊销（{@code DELETE /partners/{name}}）。</li>
 * </ul>
 *
 * <p>权限：全部先过 {@code infra:connection:view}（能看见连接），生产放行再由
 * {@link ProductionExportGuard} 按「超管权限 + 网段 + 可选签名」二次判定。
 */
@RestController
@RequestMapping("/api/infrastructure/connections/dbx-config")
public class InfrastructureConnectionExportController {

    private static final String AUDIT_MODULE = "infrastructure";
    private static final String BASE_URL = "/api/infrastructure/connections/dbx-config";
    private static final Object PARTNER_KEY_FILE_LOCK = new Object();

    private final InfrastructureSecurityContext securityContext;
    private final ProductionExportGuard guard;
    private final ConnectionExportAuthorizationService authorizationService;
    private final ObjectMapper objectMapper;
    private InfrastructureAuditLogger auditLogger;
    private InfraSecurityAuditService securityAuditService;

    @Autowired
    public InfrastructureConnectionExportController(InfrastructureSecurityContext securityContext,
                                                    ProductionExportGuard guard,
                                                    ConnectionExportAuthorizationService authorizationService,
                                                    ObjectMapper objectMapper) {
        this(securityContext, guard, authorizationService, objectMapper, null);
    }

    public InfrastructureConnectionExportController(InfrastructureSecurityContext securityContext,
                                                    ProductionExportGuard guard,
                                                    ConnectionExportAuthorizationService authorizationService,
                                                    ObjectMapper objectMapper,
                                                    InfrastructureAuditLogger auditLogger) {
        this.securityContext = securityContext;
        this.guard = guard;
        this.authorizationService = authorizationService;
        this.objectMapper = objectMapper;
        this.auditLogger = auditLogger;
    }

    @Autowired(required = false)
    public void setAuditLogger(InfrastructureAuditLogger auditLogger) {
        this.auditLogger = auditLogger;
    }

    @Autowired(required = false)
    public void setSecurityAuditService(InfraSecurityAuditService securityAuditService) {
        this.securityAuditService = securityAuditService;
    }

    /** 缺什么，一眼看清：控制台据此决定「直接授权」还是「提示找管理员/换网段」。 */
    @GetMapping("/authorization")
    @PreAuthorize("hasAuthority('infra:connection:view')")
    public ResponseEntity<Result<Map<String, Object>>> status(HttpServletRequest request) {
        InfraUser user = securityContext.currentUser();
        String ip = clientIp(request);
        java.util.Set<String> permissions = user == null
                ? Collections.<String>emptySet() : user.getPermissions();
        Map<String, Object> status = new LinkedHashMap<String, Object>(
                authorizationService.status(permissions, ip));
        boolean ipAllowed = guard == null || !guard.isIpAllowlistEnforced() || guard.isIpAllowed(ip);
        status.put("ipAllowed", Boolean.valueOf(ipAllowed));
        if (!ipAllowed) {
            status.put("allowed", Boolean.FALSE);
            status.put("reason", InfraSecurityAuditService.GUARD_DBX_EXPORT_IP_DENIED);
        }
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(Result.ok(status));
    }

    /** 授权码（OAuth authorize）：只对超管 + 允许网段签发，绑定不可变 userId + IP。 */
    @PostMapping("/authorize")
    @PreAuthorize("hasAuthority('infra:connection:view') and hasAuthority('infra:connection:export-production')")
    public ResponseEntity<Result<Map<String, Object>>> authorize(HttpServletRequest request) {
        InfraUser user = securityContext.currentUser();
        TrustedClientIpResolver.ResolvedClientIp resolved = resolveClientIp(request);
        String ip = resolved.getClientIp();
        if (guard != null && guard.isIpAllowlistEnforced() && !guard.isIpAllowed(ip)) {
            return ipDenied(user, "DBX_EXPORT_AUTHORIZE", "POST", BASE_URL + "/authorize",
                    "ip=" + safeToken(ip), request, resolved);
        }
        try {
            Map<String, Object> code = authorizationService.authorize(user, ip);
            recordAudit(user, "DBX_EXPORT_AUTHORIZE", "POST", BASE_URL + "/authorize",
                    true, null, "ip=" + safeToken(ip));
            return ResponseEntity.ok()
                    .cacheControl(CacheControl.noStore())
                    .body(Result.ok(code));
        } catch (ConnectionExportAuthorizationService.ExportDeniedException ex) {
            recordAudit(user, "DBX_EXPORT_AUTHORIZE", "POST", BASE_URL + "/authorize",
                    false, ex.getCode(), "ip=" + safeToken(ip));
            return denied(ex);
        }
    }

    /** 授权码换导出令牌（OAuth token）。 */
    @PostMapping("/token")
    @PreAuthorize("hasAuthority('infra:connection:view') and hasAuthority('infra:connection:export-production')")
    public ResponseEntity<Result<Map<String, Object>>> token(
            @RequestBody(required = false) Map<String, Object> body, HttpServletRequest request) {
        InfraUser user = securityContext.currentUser();
        TrustedClientIpResolver.ResolvedClientIp resolved = resolveClientIp(request);
        String ip = resolved.getClientIp();
        Map<String, Object> payload = body == null ? Collections.<String, Object>emptyMap() : body;
        Object code = payload.get("code");
        Object audience = payload.get("audience");
        String audienceText = audience == null ? ConnectionExportAuthorizationService.AUDIENCE_REST
                : String.valueOf(audience);
        if (guard != null && guard.isIpAllowlistEnforced() && !guard.isIpAllowed(ip)) {
            return ipDenied(user, "DBX_EXPORT_TOKEN", "POST", BASE_URL + "/token",
                    "audience=" + safeToken(audienceText) + ",ip=" + safeToken(ip), request, resolved);
        }
        try {
            Map<String, Object> token = authorizationService.exchange(
                    code == null ? null : String.valueOf(code),
                    user, ip,
                    audience == null ? null : String.valueOf(audience));
            recordAudit(user, "DBX_EXPORT_TOKEN", "POST", BASE_URL + "/token",
                    true, null, "audience=" + safeToken(audienceText) + ",ip=" + safeToken(ip));
            return ResponseEntity.ok()
                    .cacheControl(CacheControl.noStore())
                    .body(Result.ok(token));
        } catch (ConnectionExportAuthorizationService.ExportDeniedException ex) {
            recordAudit(user, "DBX_EXPORT_TOKEN", "POST", BASE_URL + "/token",
                    false, ex.getCode(), "audience=" + safeToken(audienceText) + ",ip=" + safeToken(ip));
            return denied(ex);
        }
    }

    /**
     * 查看已登记的授权机器公钥摘要（名称 + SHA-256 指纹 + 来源），永不返回私钥。
     * 需超管权限 + 允许网段。
     */
    @GetMapping("/partners")
    @PreAuthorize("hasAuthority('infra:connection:view') and hasAuthority('infra:connection:export-production')")
    public ResponseEntity<Result<Map<String, Object>>> listPartnerKeys(HttpServletRequest request) {
        InfraUser user = securityContext.currentUser();
        TrustedClientIpResolver.ResolvedClientIp resolved = resolveClientIp(request);
        String ip = resolved.getClientIp();
        if (guard != null && guard.isIpAllowlistEnforced() && !guard.isIpAllowed(ip)) {
            return ipDenied(user, "DBX_PARTNER_KEY_LIST", "GET", BASE_URL + "/partners",
                    "ip=" + safeToken(ip), request, resolved);
        }
        ProductionExportGuard.Decision decision = guard.evaluate(
                user == null ? Collections.<String>emptySet() : user.getPermissions(), ip);
        if (!decision.allowed) {
            recordAudit(user, "DBX_PARTNER_KEY_LIST", "GET", BASE_URL + "/partners",
                    false, decision.reason, "ip=" + safeToken(ip));
            return denied(new ConnectionExportAuthorizationService.ExportDeniedException(
                    decision.reason, guard.requirements(
                    user == null ? Collections.<String>emptySet() : user.getPermissions(), ip)));
        }
        List<Map<String, Object>> partners = guard.listPartnerFingerprints();
        recordAudit(user, "DBX_PARTNER_KEY_LIST", "GET", BASE_URL + "/partners",
                true, null, "count=" + partners.size() + ",ip=" + safeToken(ip));
        Map<String, Object> result = new LinkedHashMap<String, Object>();
        result.put("partners", partners);
        result.put("count", partners.size());
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(Result.ok(result));
    }

    /**
     * 为指定服务器登记或签发 RSA 公钥：
     * <ul>
     *   <li><b>BYOK 模式</b>（推荐）：请求携带 {@code publicKeyPem}（X.509 PEM，RSA ≥ 2048 位），
     *       服务端不生成私钥、只校验并持久化公钥（即使 {@code allow-partner-key-generation=false} 也可登记）；</li>
     *   <li><b>服务端生成模式</b>：请求未带 {@code publicKeyPem} 时需开启
     *       {@code allow-partner-key-generation=true}，<b>私钥只回这一次</b>，本机只登记公钥。</li>
     * </ul>
     */
    @PostMapping("/partners")
    @PreAuthorize("hasAuthority('infra:connection:view') and hasAuthority('infra:connection:export-production')")
    public ResponseEntity<Result<Map<String, Object>>> issuePartnerKey(
            @RequestBody(required = false) Map<String, Object> body, HttpServletRequest request) {
        InfraUser user = securityContext.currentUser();
        TrustedClientIpResolver.ResolvedClientIp resolved = resolveClientIp(request);
        String ip = resolved.getClientIp();
        Map<String, Object> payload = body == null ? Collections.<String, Object>emptyMap() : body;
        String name = payload.get("name") == null ? null : String.valueOf(payload.get("name")).trim();
        Object rawPem = payload.get("publicKeyPem");
        String publicKeyPem = rawPem == null ? null : String.valueOf(rawPem).trim();
        boolean byok = publicKeyPem != null && !publicKeyPem.isEmpty();
        String auditAction = byok ? "DBX_PARTNER_KEY_REGISTER" : "DBX_PARTNER_KEY_ISSUE";

        if (guard != null && guard.isIpAllowlistEnforced() && !guard.isIpAllowed(ip)) {
            return ipDenied(user, auditAction, "POST", BASE_URL + "/partners",
                    "partner=" + safeToken(name) + ",ip=" + safeToken(ip), request, resolved);
        }

        ProductionExportGuard.Decision decision = guard.evaluate(
                user == null ? Collections.<String>emptySet() : user.getPermissions(), ip);
        if (!decision.allowed) {
            recordAudit(user, auditAction, "POST", BASE_URL + "/partners",
                    false, decision.reason, "partner=" + safeToken(name) + ",ip=" + safeToken(ip));
            return denied(new ConnectionExportAuthorizationService.ExportDeniedException(
                    decision.reason, guard.requirements(
                    user == null ? Collections.<String>emptySet() : user.getPermissions(), ip)));
        }
        if (name == null || !name.matches("[A-Za-z0-9._-]{2,64}")) {
            recordAudit(user, auditAction, "POST", BASE_URL + "/partners",
                    false, "PARTNER_NAME_INVALID", "ip=" + safeToken(ip));
            return error(HttpStatus.BAD_REQUEST, "PARTNER_NAME_INVALID",
                    "name 需 2–64 位字母/数字/点/下划线/连字符");
        }
        if (byok) {
            return registerByokPartnerKey(user, ip, name, publicKeyPem);
        }
        if (!guard.getProperties().isAllowPartnerKeyGeneration()) {
            recordAudit(user, "DBX_PARTNER_KEY_ISSUE", "POST", BASE_URL + "/partners",
                    false, "PARTNER_KEY_GENERATION_DISABLED",
                    "partner=" + safeToken(name) + ",ip=" + safeToken(ip));
            return error(HttpStatus.FORBIDDEN, "PARTNER_KEY_GENERATION_DISABLED",
                    "未开启 partner 密钥签发：请上传对方公钥 publicKeyPem（BYOK 模式），或置 infrastructure.connection-export.allow-partner-key-generation=true 后重试");
        }
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            KeyPair pair = generator.generateKeyPair();
            String publicKey = Base64.getEncoder().encodeToString(pair.getPublic().getEncoded());
            String privateKeyPem = "-----BEGIN PRIVATE KEY-----\n"
                    + wrap(Base64.getEncoder().encodeToString(pair.getPrivate().getEncoded()))
                    + "\n-----END PRIVATE KEY-----";
            String fingerprint = ProductionExportGuard.sha256Hex(
                    pair.getPublic().getEncoded()).substring(0, 16);
            synchronized (PARTNER_KEY_FILE_LOCK) {
                Map<String, String> keys = readPartnerKeys();
                keys.put(name, publicKey);
                writePartnerKeys(keys);
                guard.invalidatePartnerKeyCache();
            }
            recordAudit(user, "DBX_PARTNER_KEY_ISSUE", "POST", BASE_URL + "/partners",
                    true, null, "partner=" + name + ",mode=generated,fp=" + fingerprint + ",ip=" + safeToken(ip));
            Map<String, Object> result = new LinkedHashMap<String, Object>();
            result.put("name", name);
            result.put("mode", "generated");
            result.put("keyBits", Integer.valueOf(2048));
            result.put("publicKeyFingerprint", fingerprint);
            result.put("privateKeyPem", privateKeyPem);
            result.put("note", "私钥只显示这一次；装到指定服务器并用它签名/解密信封。本机已登记公钥（不存私钥）。");
            return ResponseEntity.ok()
                    .cacheControl(CacheControl.noStore())
                    .body(Result.ok(result));
        } catch (Exception ex) {
            recordAudit(user, "DBX_PARTNER_KEY_ISSUE", "POST", BASE_URL + "/partners",
                    false, "PARTNER_KEY_FAILED", "partner=" + name + ",ip=" + safeToken(ip));
            return error(HttpStatus.INTERNAL_SERVER_ERROR, "PARTNER_KEY_FAILED",
                    "密钥生成失败：" + ex.getClass().getSimpleName());
        }
    }

    private ResponseEntity<Result<Map<String, Object>>> registerByokPartnerKey(
            InfraUser user, String ip, String name, String publicKeyPem) {
        String upperPem = publicKeyPem.toUpperCase(Locale.ROOT);
        if (upperPem.contains("PRIVATE KEY")) {
            recordAudit(user, "DBX_PARTNER_KEY_REGISTER", "POST", BASE_URL + "/partners",
                    false, "PARTNER_PUBLIC_KEY_INVALID",
                    "partner=" + name + ",reason=private_key_rejected,ip=" + safeToken(ip));
            return error(HttpStatus.BAD_REQUEST, "PARTNER_PUBLIC_KEY_INVALID",
                    "禁止上传私钥：请仅提供 X.509 PEM 公钥（-----BEGIN PUBLIC KEY-----）");
        }
        RSAPublicKey rsaKey;
        try {
            PublicKey parsed = ProductionExportGuard.parsePublicKey(publicKeyPem);
            if (!(parsed instanceof RSAPublicKey)) {
                recordAudit(user, "DBX_PARTNER_KEY_REGISTER", "POST", BASE_URL + "/partners",
                        false, "PARTNER_PUBLIC_KEY_INVALID",
                        "partner=" + name + ",reason=non_rsa_key,ip=" + safeToken(ip));
                return error(HttpStatus.BAD_REQUEST, "PARTNER_PUBLIC_KEY_INVALID",
                        "仅支持 RSA 公钥（X.509 PEM 格式，至少 2048 位）");
            }
            rsaKey = (RSAPublicKey) parsed;
        } catch (Exception ex) {
            recordAudit(user, "DBX_PARTNER_KEY_REGISTER", "POST", BASE_URL + "/partners",
                    false, "PARTNER_PUBLIC_KEY_INVALID",
                    "partner=" + name + ",reason=parse_failed,ip=" + safeToken(ip));
            return error(HttpStatus.BAD_REQUEST, "PARTNER_PUBLIC_KEY_INVALID",
                    "无效的 RSA 公钥 PEM：需为有效的 X.509 PUBLIC KEY（≥ 2048 位）");
        }
        int keyBits = rsaKey.getModulus().bitLength();
        if (keyBits < 2048) {
            recordAudit(user, "DBX_PARTNER_KEY_REGISTER", "POST", BASE_URL + "/partners",
                    false, "PARTNER_PUBLIC_KEY_WEAK",
                    "partner=" + name + ",bits=" + keyBits + ",ip=" + safeToken(ip));
            return error(HttpStatus.BAD_REQUEST, "PARTNER_PUBLIC_KEY_WEAK",
                    "RSA 公钥强度不足（当前 " + keyBits + " 位），要求至少 2048 位");
        }
        try {
            byte[] encoded = rsaKey.getEncoded();
            String publicKey = Base64.getEncoder().encodeToString(encoded);
            String fingerprint = ProductionExportGuard.sha256Hex(encoded).substring(0, 16);
            synchronized (PARTNER_KEY_FILE_LOCK) {
                Map<String, String> keys = readPartnerKeys();
                keys.put(name, publicKey);
                writePartnerKeys(keys);
                guard.invalidatePartnerKeyCache();
            }
            recordAudit(user, "DBX_PARTNER_KEY_REGISTER", "POST", BASE_URL + "/partners",
                    true, null, "partner=" + name + ",mode=byok,bits=" + keyBits
                            + ",fp=" + fingerprint + ",ip=" + safeToken(ip));
            Map<String, Object> result = new LinkedHashMap<String, Object>();
            result.put("name", name);
            result.put("mode", "byok");
            result.put("keyBits", Integer.valueOf(keyBits));
            result.put("publicKeyFingerprint", fingerprint);
            result.put("note", "已登记 BYOK RSA 公钥（不生成也不存储私钥）；可用于请求验签与信封加密。");
            return ResponseEntity.ok()
                    .cacheControl(CacheControl.noStore())
                    .body(Result.ok(result));
        } catch (Exception ex) {
            recordAudit(user, "DBX_PARTNER_KEY_REGISTER", "POST", BASE_URL + "/partners",
                    false, "PARTNER_KEY_FAILED", "partner=" + name + ",ip=" + safeToken(ip));
            return error(HttpStatus.INTERNAL_SERVER_ERROR, "PARTNER_KEY_FAILED",
                    "公钥登记失败：" + ex.getClass().getSimpleName());
        }
    }

    /**
     * 吊销指定授权机器的公钥（立即从持久化文件删除并失效内存缓存）。
     * 需超管权限 + 允许网段。
     */
    @DeleteMapping("/partners/{name}")
    @PreAuthorize("hasAuthority('infra:connection:view') and hasAuthority('infra:connection:export-production')")
    public ResponseEntity<Result<Map<String, Object>>> revokePartnerKey(
            @PathVariable("name") String rawName, HttpServletRequest request) {
        InfraUser user = securityContext.currentUser();
        TrustedClientIpResolver.ResolvedClientIp resolved = resolveClientIp(request);
        String ip = resolved.getClientIp();
        String name = rawName == null ? null : rawName.trim();
        if (guard != null && guard.isIpAllowlistEnforced() && !guard.isIpAllowed(ip)) {
            return ipDenied(user, "DBX_PARTNER_KEY_REVOKE", "DELETE", BASE_URL + "/partners/" + safeToken(name),
                    "partner=" + safeToken(name) + ",ip=" + safeToken(ip), request, resolved);
        }
        ProductionExportGuard.Decision decision = guard.evaluate(
                user == null ? Collections.<String>emptySet() : user.getPermissions(), ip);
        if (!decision.allowed) {
            recordAudit(user, "DBX_PARTNER_KEY_REVOKE", "DELETE", BASE_URL + "/partners/" + safeToken(name),
                    false, decision.reason, "partner=" + safeToken(name) + ",ip=" + safeToken(ip));
            return denied(new ConnectionExportAuthorizationService.ExportDeniedException(
                    decision.reason, guard.requirements(
                    user == null ? Collections.<String>emptySet() : user.getPermissions(), ip)));
        }
        if (name == null || !name.matches("[A-Za-z0-9._-]{2,64}")) {
            recordAudit(user, "DBX_PARTNER_KEY_REVOKE", "DELETE", BASE_URL + "/partners",
                    false, "PARTNER_NAME_INVALID", "ip=" + safeToken(ip));
            return error(HttpStatus.BAD_REQUEST, "PARTNER_NAME_INVALID",
                    "name 需 2–64 位字母/数字/点/下划线/连字符");
        }
        try {
            String removedPublicKey;
            synchronized (PARTNER_KEY_FILE_LOCK) {
                Map<String, String> keys = readPartnerKeys();
                removedPublicKey = keys.remove(name);
                if (removedPublicKey == null) {
                    if (guard.getProperties().getTrustedKeys().containsKey(name)) {
                        recordAudit(user, "DBX_PARTNER_KEY_REVOKE", "DELETE", BASE_URL + "/partners/" + name,
                                false, "PARTNER_KEY_STATIC_UNREVOCABLE",
                                "partner=" + name + ",ip=" + safeToken(ip));
                        return error(HttpStatus.CONFLICT, "PARTNER_KEY_STATIC_UNREVOCABLE",
                                "该公钥由静态配置文件登记，请从配置中移除后重启生效");
                    }
                    recordAudit(user, "DBX_PARTNER_KEY_REVOKE", "DELETE", BASE_URL + "/partners/" + name,
                            false, "PARTNER_KEY_NOT_FOUND", "partner=" + name + ",ip=" + safeToken(ip));
                    return error(HttpStatus.NOT_FOUND, "PARTNER_KEY_NOT_FOUND",
                            "未找到可吊销的机器公钥：" + name);
                }
                writePartnerKeys(keys);
                guard.invalidatePartnerKeyCache();
            }
            String fingerprint = ProductionExportGuard.fingerprintOf(removedPublicKey);
            recordAudit(user, "DBX_PARTNER_KEY_REVOKE", "DELETE", BASE_URL + "/partners/" + name,
                    true, null, "partner=" + name + ",fp=" + fingerprint + ",ip=" + safeToken(ip));
            Map<String, Object> result = new LinkedHashMap<String, Object>();
            result.put("name", name);
            result.put("revoked", Boolean.TRUE);
            result.put("publicKeyFingerprint", fingerprint);
            return ResponseEntity.ok()
                    .cacheControl(CacheControl.noStore())
                    .body(Result.ok(result));
        } catch (Exception ex) {
            recordAudit(user, "DBX_PARTNER_KEY_REVOKE", "DELETE", BASE_URL + "/partners/" + name,
                    false, "PARTNER_KEY_REVOKE_FAILED", "partner=" + name + ",ip=" + safeToken(ip));
            return error(HttpStatus.INTERNAL_SERVER_ERROR, "PARTNER_KEY_REVOKE_FAILED",
                    "公钥吊销失败：" + ex.getClass().getSimpleName());
        }
    }

    // ── 工具 ────────────────────────────────────────────────────────────────

    private void recordAudit(InfraUser user, String action, String method, String url,
                             boolean success, String errorMsg, String resource) {
        if (auditLogger == null) {
            return;
        }
        try {
            auditLogger.audit(InfraAuditEvent.builder()
                    .module(AUDIT_MODULE)
                    .action(action)
                    .userId(user == null ? null : user.getId())
                    .username(user == null ? null : user.getUsername())
                    .method(method)
                    .url(url)
                    .success(success)
                    .errorMsg(errorMsg)
                    .resource(resource)
                    .build());
        } catch (RuntimeException ignored) {
            // 审计落盘异常不得阻断主控流或泄露内部栈信息
        }
    }

    private static String safeToken(String value) {
        if (value == null) {
            return "-";
        }
        String sanitized = value.replaceAll("[\\r\\n\\t,; ]+", "_").trim();
        if (sanitized.isEmpty()) {
            return "-";
        }
        return sanitized.length() > 64 ? sanitized.substring(0, 64) : sanitized;
    }

    private TrustedClientIpResolver.ResolvedClientIp resolveClientIp(HttpServletRequest request) {
        if (guard != null) {
            return guard.resolveClientIp(request);
        }
        return TrustedClientIpResolver.directOnly().resolve(request);
    }

    private String clientIp(HttpServletRequest request) {
        return resolveClientIp(request).getClientIp();
    }

    private ResponseEntity<Result<Map<String, Object>>> ipDenied(
            InfraUser user,
            String action,
            String method,
            String url,
            String resource,
            HttpServletRequest request,
            TrustedClientIpResolver.ResolvedClientIp resolved) {
        boolean spoof = guard != null && guard.isSpoofSuspected(resolved);
        if (securityAuditService != null) {
            try {
                String userId = user == null || user.getId() == null ? null : String.valueOf(user.getId());
                String username = user == null ? null : user.getUsername();
                securityAuditService.recordGuardDenial(
                        InfraSecurityAuditRecord.CHANNEL_UI,
                        InfraSecurityAuditRecord.ACTOR_HUMAN,
                        userId,
                        username,
                        InfraSecurityAuditRecord.DOMAIN_DBX_EXPORT,
                        "infrastructure-export",
                        action,
                        resource,
                        null,
                        InfraSecurityAuditService.GUARD_DBX_EXPORT_IP_DENIED,
                        InfraSecurityAuditRecord.RISK_HIGH,
                        "DBX 导出来源 IP 未授权",
                        request,
                        resolved,
                        spoof);
            } catch (RuntimeException ignored) {
                // 审计落盘异常不得阻断安全拒绝响应
            }
            recordHostAuditOnly(user, action, method, url, false,
                    InfraSecurityAuditService.GUARD_DBX_EXPORT_IP_DENIED, resource);
        } else {
            recordAudit(user, action, method, url, false,
                    InfraSecurityAuditService.GUARD_DBX_EXPORT_IP_DENIED, resource);
        }
        String message = "来源 IP 不在允许网段：DBX 导出仅限已登记生产服务器 IP 调用";
        Map<String, Object> body = new LinkedHashMap<String, Object>();
        body.put("code", InfraSecurityAuditService.GUARD_DBX_EXPORT_IP_DENIED);
        body.put("errorCode", InfraSecurityAuditService.GUARD_DBX_EXPORT_IP_DENIED);
        body.put("message", message);
        if (guard != null) {
            body.put("requirements", guard.requirements(
                    user == null ? Collections.<String>emptySet() : user.getPermissions(),
                    resolved == null ? null : resolved.getClientIp()));
        }
        return ResponseEntity.status(HttpStatus.FORBIDDEN)
                .cacheControl(CacheControl.noStore())
                .contentType(MediaType.APPLICATION_JSON)
                .body(new Result<Map<String, Object>>(403, message, body));
    }

    private void recordHostAuditOnly(InfraUser user, String action, String method, String url,
                                     boolean success, String errorMsg, String resource) {
        InfrastructureAuditLogger target = auditLogger;
        if (target instanceof BridgingInfrastructureAuditLogger) {
            target = ((BridgingInfrastructureAuditLogger) target).getDelegate();
        } else if (target instanceof BridgingInfrastructureAuditLogger.BridgingNoOp) {
            target = ((BridgingInfrastructureAuditLogger.BridgingNoOp) target).getDelegate();
        }
        if (target == null) {
            return;
        }
        try {
            target.audit(InfraAuditEvent.builder()
                    .module(AUDIT_MODULE)
                    .action(action)
                    .userId(user == null ? null : user.getId())
                    .username(user == null ? null : user.getUsername())
                    .method(method)
                    .url(url)
                    .success(success)
                    .errorMsg(errorMsg)
                    .resource(resource)
                    .build());
        } catch (RuntimeException ignored) {
            // 审计落盘异常不得阻断主控流或泄露内部栈信息
        }
    }

    private ResponseEntity<Result<Map<String, Object>>> denied(
            ConnectionExportAuthorizationService.ExportDeniedException ex) {
        Map<String, Object> body = new LinkedHashMap<String, Object>();
        body.put("code", ex.getCode());
        body.put("message", messageOf(ex.getCode()));
        body.put("requirements", ex.getRequirements());
        body.put("testOnlyExport", "如需立刻拿到测试域连接，用 GET /api/infrastructure/connections/dbx-config?scope=non-production");
        return ResponseEntity.status(HttpStatus.FORBIDDEN)
                .cacheControl(CacheControl.noStore())
                .contentType(MediaType.APPLICATION_JSON)
                .body(new Result<Map<String, Object>>(403, messageOf(ex.getCode()), body));
    }

    private ResponseEntity<Result<Map<String, Object>>> error(HttpStatus status, String code, String message) {
        Map<String, Object> body = new LinkedHashMap<String, Object>();
        body.put("code", code);
        body.put("message", message);
        return ResponseEntity.status(status)
                .cacheControl(CacheControl.noStore())
                .contentType(MediaType.APPLICATION_JSON)
                .body(new Result<Map<String, Object>>(status.value(), message, body));
    }

    private static String messageOf(String code) {
        if (ProductionExportGuard.REASON_DISABLED.equals(code)) {
            return "生产导出未开启：需宿主配置 infrastructure.connection-export.enabled=true 并登记允许网段";
        }
        if (ProductionExportGuard.REASON_NO_PERMISSION.equals(code)) {
            return "缺少超级管理员权限 " + ProductionExportProperties.PERMISSION;
        }
        if (ProductionExportGuard.REASON_IP_NOT_ALLOWED.equals(code)) {
            return "来源 IP 不在允许网段：请与运行服务器同网段访问（配置 allowed-cidrs）";
        }
        if (ProductionExportGuard.REASON_SIGNATURE_REQUIRED.equals(code)) {
            return "该环境要求机器签名：请用已登记的私钥对请求签名（X-Infra-Export-* 头）";
        }
        if (ProductionExportGuard.REASON_SIGNATURE_INVALID.equals(code)) {
            return "机器签名无效或已过期（检查 keyId/时间戳/nonce/签名串）";
        }
        if ("EXPORT_CODE_INVALID".equals(code)) {
            return "授权码无效或已过期（60s 一次性）：请重新发起授权";
        }
        if ("EXPORT_CODE_SUBJECT_MISMATCH".equals(code)) {
            return "授权码与当前用户/IP 不一致：请在同一会话同一来源地址完成兑换";
        }
        return code;
    }

    private Map<String, String> readPartnerKeys() {
        String path = trustedKeyFile();
        File file = new File(path);
        if (!file.isFile()) {
            return new LinkedHashMap<String, String>();
        }
        try {
            byte[] raw = Files.readAllBytes(file.toPath());
            if (raw.length == 0) {
                return new LinkedHashMap<String, String>();
            }
            Map<String, String> parsed = objectMapper.readValue(raw, new TypeReference<Map<String, String>>() { });
            return parsed == null ? new LinkedHashMap<String, String>() : new LinkedHashMap<String, String>(parsed);
        } catch (Exception ex) {
            return new LinkedHashMap<String, String>();
        }
    }

    /** 原子落盘：写同目录临时文件后 ATOMIC_MOVE（不支持时回退 REPLACE_EXISTING），避免并发/崩毁写出半截 JSON。 */
    private void writePartnerKeys(Map<String, String> keys) throws Exception {
        String path = trustedKeyFile();
        File file = new File(path);
        File dir = file.getParentFile();
        if (dir != null && !dir.isDirectory() && !dir.mkdirs()) {
            throw new IllegalStateException("无法创建目录 " + dir);
        }
        Path target = file.toPath();
        Path parentDir = target.toAbsolutePath().getParent();
        Path tmp = Files.createTempFile(parentDir, "trusted-keys-", ".tmp");
        try {
            byte[] bytes = objectMapper.writerWithDefaultPrettyPrinter().writeValueAsBytes(keys);
            Files.write(tmp, bytes);
            try {
                Files.move(tmp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException ex) {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (Exception ex) {
            try {
                Files.deleteIfExists(tmp);
            } catch (Exception ignored) {
                // ignore cleanup failure
            }
            throw ex;
        }
    }

    private String trustedKeyFile() {
        String configured = guard.getProperties().getPartnerKeyFile();
        if (configured != null && !configured.trim().isEmpty()) {
            return configured;
        }
        return new File(new File(System.getProperty("user.home", "."), ".infra/connection-export"),
                "trusted-keys.json").getPath();
    }

    private static String wrap(String base64) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < base64.length(); i += 64) {
            sb.append(base64, i, Math.min(i + 64, base64.length())).append('\n');
        }
        return sb.toString().trim();
    }
}
