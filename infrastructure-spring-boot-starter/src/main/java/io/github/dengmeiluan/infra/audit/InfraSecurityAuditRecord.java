package io.github.dengmeiluan.infra.audit;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 基础设施统一安全审计记录（UI / REST / WS / MCP / SYSTEM 共用同一份事实账本模型）。
 *
 * <p>设计边界：
 * <ul>
 *   <li>严禁携带任何原始密码、令牌、秘钥或配置正文：所有自由文本字段在入库前经
 *       {@code InfrastructureSafeText} 与脱敏规则消毒并按列宽安全裁剪；</li>
 *   <li>纯 POJO、零 Spring 依赖，供 JDBC 存储、内存环形存储、REST 控制器、MCP 动作与单测共用；</li>
 *   <li>当宿主配置了 {@code infrastructure.audit.hmac-key} 时，{@link #integrityHash} 为规范字段串的
 *       HMAC-SHA256 十六进制封签，提供防篡改核验能力。</li>
 * </ul>
 */
public class InfraSecurityAuditRecord {

    public static final String CHANNEL_UI = "UI";
    public static final String CHANNEL_MCP = "MCP";
    public static final String CHANNEL_WS = "WS";
    public static final String CHANNEL_SYSTEM = "SYSTEM";

    public static final String ACTOR_HUMAN = "HUMAN";
    public static final String ACTOR_AI_AGENT = "AI_AGENT";
    public static final String ACTOR_MACHINE = "MACHINE";

    public static final String DOMAIN_CONNECTIONS = "CONNECTIONS";
    public static final String DOMAIN_RESOURCES = "RESOURCES";
    public static final String DOMAIN_CONFIG_CENTER = "CONFIG_CENTER";
    public static final String DOMAIN_DBX_EXPORT = "DBX_EXPORT";
    public static final String DOMAIN_MCP_ACCESS = "MCP_ACCESS";
    public static final String DOMAIN_PLATFORM_LINKS = "PLATFORM_LINKS";
    public static final String DOMAIN_SECURITY = "SECURITY";

    public static final String OUTCOME_SUCCESS = "SUCCESS";
    public static final String OUTCOME_DENIED = "DENIED";
    public static final String OUTCOME_FAILED = "FAILED";
    public static final String OUTCOME_CANCELLED = "CANCELLED";

    public static final String RISK_LOW = "LOW";
    public static final String RISK_MEDIUM = "MEDIUM";
    public static final String RISK_HIGH = "HIGH";
    public static final String RISK_CRITICAL = "CRITICAL";

    private String id;
    private long occurredAt;
    private String channel;
    private String actorType;
    private String actorId;
    private String actorName;
    /** 归属人/责任人：MCP/AI_AGENT 调用绑定签发密钥的真实人类用户名；HUMAN 操作默认 null（即 actorName 本人）。 */
    private String actorOwner;
    /** 瞬态标记：actorOwner 仅由查询侧为历史无归属人行懒补全，不参与存量行 HMAC 封签核验。 */
    private transient boolean actorOwnerEnriched;
    private String keyId;
    private String domain;
    private String module;
    private String action;
    private String resource;
    private String environment;
    private String method;
    private String path;
    private String outcome;
    private String riskLevel;
    private String guardTriggered;
    private String clientIp;
    private String remoteIp;
    private String requestId;
    private long durationMs;
    private String credentialScope;
    private String argsDigest;
    private String errorCode;
    private String errorSummary;
    private String integrityHash;

    public InfraSecurityAuditRecord() {
    }

    public Map<String, Object> toMap() {
        Map<String, Object> row = new LinkedHashMap<String, Object>();
        row.put("id", id);
        row.put("occurredAt", Long.valueOf(occurredAt));
        row.put("channel", channel);
        row.put("actorType", actorType);
        row.put("actorId", actorId);
        row.put("actorName", actorName);
        row.put("actorOwner", actorOwner);
        row.put("keyId", keyId);
        row.put("domain", domain);
        row.put("module", module);
        row.put("action", action);
        row.put("resource", resource);
        row.put("environment", environment);
        row.put("method", method);
        row.put("path", path);
        row.put("outcome", outcome);
        row.put("riskLevel", riskLevel);
        row.put("guardTriggered", guardTriggered);
        row.put("clientIp", clientIp);
        row.put("remoteIp", remoteIp);
        row.put("requestId", requestId);
        row.put("durationMs", Long.valueOf(durationMs));
        row.put("credentialScope", credentialScope);
        row.put("argsDigest", argsDigest);
        row.put("xffSpoofSuspected", Boolean.valueOf(isXffSpoofSuspected()));
        row.put("errorCode", errorCode);
        row.put("errorSummary", errorSummary);
        row.put("integrityHash", integrityHash);
        return row;
    }

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public long getOccurredAt() {
        return occurredAt;
    }

    public void setOccurredAt(long occurredAt) {
        this.occurredAt = occurredAt;
    }

    public String getChannel() {
        return channel;
    }

    public void setChannel(String channel) {
        this.channel = channel;
    }

    public String getActorType() {
        return actorType;
    }

    public void setActorType(String actorType) {
        this.actorType = actorType;
    }

    public String getActorId() {
        return actorId;
    }

    public void setActorId(String actorId) {
        this.actorId = actorId;
    }

    public String getActorName() {
        return actorName;
    }

    public void setActorName(String actorName) {
        this.actorName = actorName;
    }

    public String getActorOwner() {
        return actorOwner;
    }

    public void setActorOwner(String actorOwner) {
        this.actorOwner = actorOwner;
    }

    boolean isActorOwnerEnriched() {
        return actorOwnerEnriched;
    }

    void markActorOwnerEnriched() {
        this.actorOwnerEnriched = true;
    }

    /** 浅拷贝一份用于读侧懒补全，避免修改内存存储中的原始不可变对象。 */
    InfraSecurityAuditRecord copy() {
        InfraSecurityAuditRecord c = new InfraSecurityAuditRecord();
        c.id = this.id;
        c.occurredAt = this.occurredAt;
        c.channel = this.channel;
        c.actorType = this.actorType;
        c.actorId = this.actorId;
        c.actorName = this.actorName;
        c.actorOwner = this.actorOwner;
        c.actorOwnerEnriched = this.actorOwnerEnriched;
        c.keyId = this.keyId;
        c.domain = this.domain;
        c.module = this.module;
        c.action = this.action;
        c.resource = this.resource;
        c.environment = this.environment;
        c.method = this.method;
        c.path = this.path;
        c.outcome = this.outcome;
        c.riskLevel = this.riskLevel;
        c.guardTriggered = this.guardTriggered;
        c.clientIp = this.clientIp;
        c.remoteIp = this.remoteIp;
        c.requestId = this.requestId;
        c.durationMs = this.durationMs;
        c.credentialScope = this.credentialScope;
        c.argsDigest = this.argsDigest;
        c.errorCode = this.errorCode;
        c.errorSummary = this.errorSummary;
        c.integrityHash = this.integrityHash;
        return c;
    }

    public String getKeyId() {
        return keyId;
    }

    public void setKeyId(String keyId) {
        this.keyId = keyId;
    }

    public String getDomain() {
        return domain;
    }

    public void setDomain(String domain) {
        this.domain = domain;
    }

    public String getModule() {
        return module;
    }

    public void setModule(String module) {
        this.module = module;
    }

    public String getAction() {
        return action;
    }

    public void setAction(String action) {
        this.action = action;
    }

    public String getResource() {
        return resource;
    }

    public void setResource(String resource) {
        this.resource = resource;
    }

    public String getEnvironment() {
        return environment;
    }

    public void setEnvironment(String environment) {
        this.environment = environment;
    }

    public String getMethod() {
        return method;
    }

    public void setMethod(String method) {
        this.method = method;
    }

    public String getPath() {
        return path;
    }

    public void setPath(String path) {
        this.path = path;
    }

    public String getOutcome() {
        return outcome;
    }

    public void setOutcome(String outcome) {
        this.outcome = outcome;
    }

    public String getRiskLevel() {
        return riskLevel;
    }

    public void setRiskLevel(String riskLevel) {
        this.riskLevel = riskLevel;
    }

    public String getGuardTriggered() {
        return guardTriggered;
    }

    public void setGuardTriggered(String guardTriggered) {
        this.guardTriggered = guardTriggered;
    }

    public String getClientIp() {
        return clientIp;
    }

    public void setClientIp(String clientIp) {
        this.clientIp = clientIp;
    }

    public String getRemoteIp() {
        return remoteIp;
    }

    public void setRemoteIp(String remoteIp) {
        this.remoteIp = remoteIp;
    }

    public String getRequestId() {
        return requestId;
    }

    public void setRequestId(String requestId) {
        this.requestId = requestId;
    }

    public long getDurationMs() {
        return durationMs;
    }

    public void setDurationMs(long durationMs) {
        this.durationMs = durationMs;
    }

    public String getCredentialScope() {
        return credentialScope;
    }

    public void setCredentialScope(String credentialScope) {
        this.credentialScope = credentialScope;
    }

    public String getArgsDigest() {
        return argsDigest;
    }

    public void setArgsDigest(String argsDigest) {
        this.argsDigest = argsDigest;
    }

    /**
     * 零 DDL 兼容判定：基于 {@code argsDigest} 中的结构化标记 {@code xffSpoof=true}
     * 识别是否存在高置信来源 IP 伪造特征，不破坏存量记录的 HMAC 封签。
     */
    public boolean isXffSpoofSuspected() {
        return argsDigest != null && argsDigest.contains("xffSpoof=true");
    }

    public String getErrorCode() {
        return errorCode;
    }

    public void setErrorCode(String errorCode) {
        this.errorCode = errorCode;
    }

    public String getErrorSummary() {
        return errorSummary;
    }

    public void setErrorSummary(String errorSummary) {
        this.errorSummary = errorSummary;
    }

    public String getIntegrityHash() {
        return integrityHash;
    }

    public void setIntegrityHash(String integrityHash) {
        this.integrityHash = integrityHash;
    }
}
