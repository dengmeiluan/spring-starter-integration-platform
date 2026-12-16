package io.github.dengmeiluan.infra.export;

import io.github.dengmeiluan.infra.security.TrustedClientIpResolver;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 生产连接导出授权（2026-11-24，用户点名的安全要求）。
 *
 * <p>「能拿到 DBX 生产导出配置」本身就是敏感能力：导出文件里有生产端点坐标。
 * 因此带生产行的导出必须同时满足三层——<b>超级管理员权限 + 来源网段 + 机器身份</b>：
 * <ol>
 *   <li>{@link #permission}：宿主必须把 {@code infra:connection:export-production}
 *       授给超管角色；没有它，任何生产导出一律 403（不是隐藏按钮，是服务端拒绝）；</li>
 *   <li>{@link #allowedCidrs}：来源 IP 必须落在配置网段内（默认空 = 全拒，fail-closed）；</li>
 *   <li>RSA：{@link #requireSignature} 为真时，机器调用方必须用**私钥签名**请求；
 *       公钥登记在 {@link #trustedKeys}（keyId → Base64 DER / PEM）。
 *       本机可用 {@code POST /connections/dbx-config/partners} 为指定服务器**签发密钥对**：
 *       私钥一次性返回、装到对方服务器；本机只留公钥——这是唯一安全的持有方向。</li>
 * </ol>
 *
 * <h3>OAuth（浏览器体验）</h3>
 * 浏览器里的超管不应被要求手工签名：授权接口签发短时 {@code code}，换取一次性
 * {@code token}（OAuth 授权码语义，见 {@link ConnectionExportAuthorizationService}）。
 * 机器调用方仍可用 RSA 直签导出。两条路径都要求前两层，RSA 只决定「机器怎么证明自己」。
 *
 * <h3>MCP</h3>
 * MCP 传输没有自定义 header，RSA 无法搭乘；因此 MCP 生产导出只有两条路：
 * 契约条件全满足（超管 key + 显式开关 {@link #allowMcpProductionExport}），或
 * 携带控制台签发的 {@code exportToken}（一次性、120s）。默认只导出测试域行，
 * 并把被省略的生产行数如实写在 {@code omittedProduction}。
 */
@ConfigurationProperties("infrastructure.connection-export")
public class ProductionExportProperties {

    /** 生产导出的「超级管理员」权限串（宿主角色需显式授予）。 */
    public static final String PERMISSION = "infra:connection:export-production";

    /** 总开关；false 时带生产行的导出永远拒绝（测试域行仍可导出）。 */
    private boolean enabled = false;

    /** 允许的来源网段（IPv4/IPv6 CIDR 或精确 IP）；空 = 全拒。 */
    private List<String> allowedCidrs = new ArrayList<String>();

    /**
     * 是否采信可信反代传来的 {@code X-Forwarded-For} / {@code X-Real-IP}。
     * 默认 false（直连地址才是不可伪造的；只有宿主确认自己在可信反代之后才可打开）。
     */
    private boolean trustForwardedFor = false;

    /** 可信反代 IP/CIDR 列表（仅当 {@code trustForwardedFor=true} 且直连对端命中本集合时解析 XFF）。 */
    private List<String> trustedProxies =
            new ArrayList<String>(TrustedClientIpResolver.DEFAULT_TRUSTED_PROXIES);

    /** 机器调用方是否必须 RSA 签名（浏览器 OAuth 票据路径不受此开关影响）。 */
    private boolean requireSignature = false;

    /** 登记的机器公钥：keyId → Base64(DER) 或 PEM。 */
    private Map<String, String> trustedKeys = new LinkedHashMap<String, String>();

    /** 签名时间戳容差（秒），防重放窗口。 */
    private int clockSkewSeconds = 300;

    /** OAuth 授权码 TTL（秒）。 */
    private int codeTtlSeconds = 60;

    /** OAuth 导出令牌 TTL（秒）。 */
    private int ticketTtlSeconds = 120;

    /** 签名 nonce 去重窗口（秒）。 */
    private int nonceTtlSeconds = 600;

    /**
     * MCP 侧是否允许「超管 key 直接导出生产行」（无需控制台票据）。
     * 默认 false：AI 默认只拿到测试域行；需要生产坐标时由超管在控制台签发票据。
     */
    private boolean allowMcpProductionExport = false;

    /** 是否允许超管在控制台为指定服务器签发 RSA 密钥对（默认 false，需显式开启）。 */
    private boolean allowPartnerKeyGeneration = false;

    /** 签发的机器公钥落盘文件；空 = {@code ~/.infra/connection-export/trusted-keys.json}。 */
    private String partnerKeyFile = "";

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public List<String> getAllowedCidrs() {
        return allowedCidrs;
    }

    public void setAllowedCidrs(List<String> allowedCidrs) {
        this.allowedCidrs = allowedCidrs == null ? new ArrayList<String>() : allowedCidrs;
    }

    public boolean isTrustForwardedFor() {
        return trustForwardedFor;
    }

    public void setTrustForwardedFor(boolean trustForwardedFor) {
        this.trustForwardedFor = trustForwardedFor;
    }

    public List<String> getTrustedProxies() {
        return trustedProxies;
    }

    public void setTrustedProxies(List<String> trustedProxies) {
        this.trustedProxies = trustedProxies == null ? new ArrayList<String>() : trustedProxies;
    }

    public boolean isRequireSignature() {
        return requireSignature;
    }

    public void setRequireSignature(boolean requireSignature) {
        this.requireSignature = requireSignature;
    }

    public Map<String, String> getTrustedKeys() {
        return trustedKeys;
    }

    public void setTrustedKeys(Map<String, String> trustedKeys) {
        this.trustedKeys = trustedKeys == null ? new LinkedHashMap<String, String>() : trustedKeys;
    }

    public int getClockSkewSeconds() {
        return clockSkewSeconds;
    }

    public void setClockSkewSeconds(int clockSkewSeconds) {
        this.clockSkewSeconds = clockSkewSeconds;
    }

    public int getCodeTtlSeconds() {
        return codeTtlSeconds;
    }

    public void setCodeTtlSeconds(int codeTtlSeconds) {
        this.codeTtlSeconds = codeTtlSeconds;
    }

    public int getTicketTtlSeconds() {
        return ticketTtlSeconds;
    }

    public void setTicketTtlSeconds(int ticketTtlSeconds) {
        this.ticketTtlSeconds = ticketTtlSeconds;
    }

    public int getNonceTtlSeconds() {
        return nonceTtlSeconds;
    }

    public void setNonceTtlSeconds(int nonceTtlSeconds) {
        this.nonceTtlSeconds = nonceTtlSeconds;
    }

    public boolean isAllowMcpProductionExport() {
        return allowMcpProductionExport;
    }

    public void setAllowMcpProductionExport(boolean allowMcpProductionExport) {
        this.allowMcpProductionExport = allowMcpProductionExport;
    }

    public boolean isAllowPartnerKeyGeneration() {
        return allowPartnerKeyGeneration;
    }

    public void setAllowPartnerKeyGeneration(boolean allowPartnerKeyGeneration) {
        this.allowPartnerKeyGeneration = allowPartnerKeyGeneration;
    }

    public String getPartnerKeyFile() {
        return partnerKeyFile;
    }

    public void setPartnerKeyFile(String partnerKeyFile) {
        this.partnerKeyFile = partnerKeyFile;
    }
}
