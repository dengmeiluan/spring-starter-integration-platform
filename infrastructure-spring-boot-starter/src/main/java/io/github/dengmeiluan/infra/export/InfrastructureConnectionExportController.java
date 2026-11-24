package io.github.dengmeiluan.infra.export;

import com.fasterxml.jackson.databind.ObjectMapper;

import io.github.dengmeiluan.infra.common.Result;
import io.github.dengmeiluan.infra.spi.InfraUser;
import io.github.dengmeiluan.infra.spi.InfrastructureSecurityContext;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import javax.servlet.http.HttpServletRequest;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * DBX 生产导出授权面（2026-11-24）。
 *
 * <p>三个端点对应 OAuth 授权码流程：查状态（缺什么）→ 取 code → 换 token；
 * 另有「签发机器公钥」供指定服务器做 RSA 签名调用（私钥只回一次）。
 *
 * <p>权限：全部先过 {@code infra:connection:view}（能看见连接），生产放行再由
 * {@link ProductionExportGuard} 按「超管权限 + 网段 + 可选签名」二次判定。
 * 两层是不同维度：前者是「你能进这个模块」，后者是「你能导出生产坐标」。
 */
@RestController
@RequestMapping("/api/infrastructure/connections/dbx-config")
public class InfrastructureConnectionExportController {

    private final InfrastructureSecurityContext securityContext;
    private final ProductionExportGuard guard;
    private final ConnectionExportAuthorizationService authorizationService;
    private final ObjectMapper objectMapper;

    public InfrastructureConnectionExportController(InfrastructureSecurityContext securityContext,
                                                    ProductionExportGuard guard,
                                                    ConnectionExportAuthorizationService authorizationService,
                                                    ObjectMapper objectMapper) {
        this.securityContext = securityContext;
        this.guard = guard;
        this.authorizationService = authorizationService;
        this.objectMapper = objectMapper;
    }

    /** 缺什么，一眼看清：控制台据此决定「直接授权」还是「提示找管理员/换网段」。 */
    @GetMapping("/authorization")
    @PreAuthorize("hasAuthority('infra:connection:view')")
    public ResponseEntity<Result<Map<String, Object>>> status(HttpServletRequest request) {
        InfraUser user = securityContext.currentUser();
        Map<String, Object> status = authorizationService.status(
                user == null ? Collections.<String>emptySet() : user.getPermissions(),
                clientIp(request));
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(Result.ok(status));
    }

    /** 授权码（OAuth authorize）：只对超管 + 允许网段签发。 */
    @PostMapping("/authorize")
    @PreAuthorize("hasAuthority('infra:connection:view')")
    public ResponseEntity<Result<Map<String, Object>>> authorize(HttpServletRequest request) {
        InfraUser user = securityContext.currentUser();
        try {
            Map<String, Object> code = authorizationService.authorize(
                    user == null ? Collections.<String>emptySet() : user.getPermissions(),
                    clientIp(request), user == null ? null : user.getUsername());
            return ResponseEntity.ok()
                    .cacheControl(CacheControl.noStore())
                    .body(Result.ok(code));
        } catch (ConnectionExportAuthorizationService.ExportDeniedException ex) {
            return denied(ex);
        }
    }

    /** 授权码换导出令牌（OAuth token）。 */
    @PostMapping("/token")
    @PreAuthorize("hasAuthority('infra:connection:view')")
    public ResponseEntity<Result<Map<String, Object>>> token(
            @RequestBody(required = false) Map<String, Object> body, HttpServletRequest request) {
        InfraUser user = securityContext.currentUser();
        Map<String, Object> payload = body == null ? Collections.<String, Object>emptyMap() : body;
        Object code = payload.get("code");
        Object audience = payload.get("audience");
        try {
            Map<String, Object> token = authorizationService.exchange(
                    code == null ? null : String.valueOf(code),
                    user == null ? Collections.<String>emptySet() : user.getPermissions(),
                    clientIp(request), user == null ? null : user.getUsername(),
                    audience == null ? null : String.valueOf(audience));
            return ResponseEntity.ok()
                    .cacheControl(CacheControl.noStore())
                    .body(Result.ok(token));
        } catch (ConnectionExportAuthorizationService.ExportDeniedException ex) {
            return denied(ex);
        }
    }

    /**
     * 为指定服务器签发 RSA 密钥对：**私钥只回这一次**，本机只登记公钥。
     *
     * <p>方向不可反：让「指定服务器拿公钥来签名」在密码学上不成立。正确姿势是
     * 本机生成对、把私钥交给对方保管、本机留公钥验签——本端点就是干这个。
     * 需要 {@code allow-partner-key-generation=true}（默认关）且过守卫，
     * 防止有人把「生成钥匙」当成绕过授权的新后门。
     */
    @PostMapping("/partners")
    @PreAuthorize("hasAuthority('infra:connection:view')")
    public ResponseEntity<Result<Map<String, Object>>> issuePartnerKey(
            @RequestBody(required = false) Map<String, Object> body, HttpServletRequest request) {
        InfraUser user = securityContext.currentUser();
        Map<String, Object> payload = body == null ? Collections.<String, Object>emptyMap() : body;
        String name = payload.get("name") == null ? null : String.valueOf(payload.get("name")).trim();
        ProductionExportGuard.Decision decision = guard.evaluate(
                user == null ? Collections.<String>emptySet() : user.getPermissions(), clientIp(request));
        if (!decision.allowed) {
            return denied(new ConnectionExportAuthorizationService.ExportDeniedException(
                    decision.reason, guard.requirements(
                    user == null ? Collections.<String>emptySet() : user.getPermissions(), clientIp(request))));
        }
        if (!guard.getProperties().isAllowPartnerKeyGeneration()) {
            return error(HttpStatus.FORBIDDEN, "PARTNER_KEY_GENERATION_DISABLED",
                    "未开启 partner 密钥签发：置 infrastructure.connection-export.allow-partner-key-generation=true 后重试");
        }
        if (name == null || !name.matches("[A-Za-z0-9._-]{2,64}")) {
            return error(HttpStatus.BAD_REQUEST, "PARTNER_NAME_INVALID",
                    "name 需 2–64 位字母/数字/点/下划线/连字符");
        }
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            KeyPair pair = generator.generateKeyPair();
            String publicKey = Base64.getEncoder().encodeToString(pair.getPublic().getEncoded());
            String privateKeyPem = "-----BEGIN PRIVATE KEY-----\n"
                    + wrap(Base64.getEncoder().encodeToString(pair.getPrivate().getEncoded()))
                    + "\n-----END PRIVATE KEY-----";
            Map<String, String> keys = readPartnerKeys();
            keys.put(name, publicKey);
            writePartnerKeys(keys);
            Map<String, Object> result = new LinkedHashMap<String, Object>();
            result.put("name", name);
            result.put("publicKeyFingerprint", ProductionExportGuard.sha256Hex(
                    pair.getPublic().getEncoded()).substring(0, 16));
            result.put("privateKeyPem", privateKeyPem);
            result.put("note", "私钥只显示这一次；装到指定服务器并用它签名。本机已登记公钥（不存私钥）。");
            return ResponseEntity.ok()
                    .cacheControl(CacheControl.noStore())
                    .body(Result.ok(result));
        } catch (Exception ex) {
            return error(HttpStatus.INTERNAL_SERVER_ERROR, "PARTNER_KEY_FAILED",
                    "密钥生成失败：" + ex.getClass().getSimpleName());
        }
    }

    // ── 工具 ────────────────────────────────────────────────────────────────

    private String clientIp(HttpServletRequest request) {
        if (request == null) {
            return null;
        }
        // 默认直连地址（不可伪造）；只有宿主显式 trust-forwarded-for=true（可信反代之后）才采信首跳。
        if (guard != null && guard.getProperties().isTrustForwardedFor()) {
            String forwarded = request.getHeader("X-Forwarded-For");
            if (forwarded != null && !forwarded.trim().isEmpty()) {
                return forwarded.split(",")[0].trim();
            }
        }
        return request.getRemoteAddr();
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
            return new ObjectMapper().readValue(raw, new com.fasterxml.jackson.core.type.TypeReference<Map<String, String>>() { });
        } catch (Exception ex) {
            return new LinkedHashMap<String, String>();
        }
    }

    private void writePartnerKeys(Map<String, String> keys) throws Exception {
        String path = trustedKeyFile();
        File file = new File(path);
        File dir = file.getParentFile();
        if (dir != null && !dir.isDirectory() && !dir.mkdirs()) {
            throw new IllegalStateException("无法创建目录 " + dir);
        }
        objectMapper.writerWithDefaultPrettyPrinter().writeValue(file, keys);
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
