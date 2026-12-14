package io.github.dengmeiluan.infra.mcp.key;

import io.github.dengmeiluan.infra.common.Result;
import io.github.dengmeiluan.infra.spi.InfraUser;
import io.github.dengmeiluan.infra.mcp.audit.McpCallCsv;
import io.github.dengmeiluan.infra.mcp.audit.McpCallFilter;
import io.github.dengmeiluan.infra.spi.InfrastructureSecurityContext;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * MCP 密钥面板数据面：{@code /api/infrastructure/mcp/keys}（六个端点，契约见 docs/MCP.md §8.2）。
 *
 * <p>与 {@code McpAdminController} 同一个门禁口径：走**宿主会话权限**（不是 MCP 的 Bearer key）——
 * 「签一把新 key」的人必须先是一个登录态的人，否则外部客户端就能自我扩张权限。
 *
 * <h3>三条安全口径（缺一条面板就是新的泄漏面）</h3>
 * <ol>
 *   <li>成功响应一律 {@code Cache-Control: no-store}：签发/轮换响应体里有**完整明文**，
 *       任何中间缓存留存都等于把凭据抄了一份到日志/代理里。</li>
 *   <li>明文只在 {@code POST /} 与 {@code POST /{id}/rotate} 的响应里出现；
 *       列表与详情走 {@link McpKeyRecord#redacted()}（永不含 keyHash 与密文）。</li>
 *   <li>权限分离：看台账（{@code infra:mcp:overview}）≠ 能签发（{@code infra:mcp:key:issue}）
 *       ≠ 能撤销（{@code infra:mcp:key:revoke}）。</li>
 * </ol>
 *
 * <h3>为什么不是构造型（@RestController）</h3>
 * 同 {@code McpAdminController}/{@code McpController}：{@code @ComponentScan("io.github.dengmeiluan.infra")}
 * 会**无条件**收录构造型 bean，绕过 {@code infrastructure.mcp.enabled} 闸门，于是关闭态宿主里
 * 这个 bean 会被创建却拿不到 {@code McpKeyService} → 启动失败。故用类级 {@code @RequestMapping} +
 * {@code @ResponseBody}，仅由自动配置的 {@code @Bean} 在开关打开时注册。
 */
@RequestMapping("/api/infrastructure/mcp/keys")
@ResponseBody
public class McpKeyAdminController {

    private final McpKeyService service;
    /** 宿主安全上下文；未提供时为 null（MCP 可独立于核心开门，见自动配置注释）。 */
    private final InfrastructureSecurityContext securityContext;
    /** 浏览器在线只读试调编排器（可选软注入，独立开门/单测时允许为 null）。 */
    private final McpKeyLiveProbeService liveProbeService;

    public McpKeyAdminController(McpKeyService service, InfrastructureSecurityContext securityContext) {
        this(service, securityContext, null);
    }

    public McpKeyAdminController(McpKeyService service,
                                 InfrastructureSecurityContext securityContext,
                                 McpKeyLiveProbeService liveProbeService) {
        this.service = service;
        this.securityContext = securityContext;
        this.liveProbeService = liveProbeService;
    }

    /** key 台账（redacted）+ 面板伴生信息（调用者 / 上限 / 可签发工具面 / 保留期）。 */
    @GetMapping
    @PreAuthorize("hasAuthority('" + McpKeyPermissions.OVERVIEW + "')")
    public ResponseEntity<Result<Map<String, Object>>> list() {
        return ok(new Body() {
            @Override
            public Map<String, Object> get() {
                McpKeyService.Caller caller = caller();
                Map<String, Object> body = service.envelope(caller);
                body.put("keys", redacted(service.list(caller)));
                return body;
            }
        });
    }

    /**
     * 调用审计（P2：读独立审计存储 {@code McpCallAuditStore}，不再是 key 记录上的 100 条预览）。
     *
     * <p>响应带 {@code source}（persistent / memory）、{@code retentionDays}（生效值，&gt;=7）、
     * {@code count}，以及 {@code durable}/{@code store} 两个排障位——
     * 「这份账本重启后还在吗」必须能从响应里直接读出来，而不是靠人记住本次部署的选档。
     *
     * <p>非 ADMIN 指定他人 key → 403：判定在 service 内完成（越权必须在**读存储之前**判定，
     * 先读再过滤仍然会产生查询副作用），这里只负责把异常落成 HTTP 状态。
     */
    @GetMapping("/calls")
    @PreAuthorize("hasAuthority('" + McpKeyPermissions.OVERVIEW + "')")
    public ResponseEntity<Result<Map<String, Object>>> calls(
            @RequestParam(value = "keyId", required = false) final String keyId,
            @RequestParam(value = "limit", required = false) final Integer limit,
            @RequestParam(value = "offset", required = false) final Integer offset,
            @RequestParam(value = "keyword", required = false) final String keyword,
            @RequestParam(value = "window", required = false) final String window,
            @RequestParam(value = "status", required = false) final String status,
            @RequestParam(value = "minMs", required = false) final Integer minMs) {
        return ok(new Body() {
            @Override
            public Map<String, Object> get() {
                // 筛选在服务端做：面板默认 500 行、每行带 UA/IP，一页接近 800KB，
                // 而常见动作是「只看今天失败的」——不该为被筛掉的行付传输与解析成本。
                return service.calls(caller(), keyId, limit, offset, keyword, window, status, minMs);
            }
        });
    }

    /**
     * 导出调用留档（CSV）。
     *
     * <p>为什么单独一个端点而不是让前端拼：面板一次只加载窗口内留档（limit 上限 2000），
     * 前端拼只能导出「已加载的那部分」；而导出的典型用途是「把一段时间的账交给别人」。
     * 这里复用 {@link McpKeyService#calls} 的同一套夹取与越权判定——
     * 导出范围与面板口径一致，并在响应头里如实标注条数与被截断。
     *
     * <p>权限复用 {@code infra:mcp:overview}：能看到留档的人就能导出留档，
     * 不额外发明一个「导出权限」（那会变成又一个可能没人能授予的幽灵权限）。
     */
    @GetMapping(value = "/calls/export", produces = "text/csv;charset=UTF-8")
    @PreAuthorize("hasAuthority('" + McpKeyPermissions.OVERVIEW + "')")
    public ResponseEntity<byte[]> exportCalls(
            @RequestParam(value = "keyId", required = false) final String keyId,
            @RequestParam(value = "limit", required = false) final Integer limit,
            @RequestParam(value = "keyword", required = false) final String keyword,
            @RequestParam(value = "window", required = false) final String window,
            @RequestParam(value = "status", required = false) final String status,
            @RequestParam(value = "minMs", required = false) final Integer minMs,
            @RequestParam(value = "format", required = false) final String format) {
        // **不要**在这里自己再筛一遍、再把结果覆盖进 view：那样 byKey / byTool / byHour
        // 仍是**未筛选**那份的聚合——导出汇总会带着被筛掉的行，而明细却已经筛过。
        // 这类不一致不会报错，只会让「导出的汇总」与「导出的明细」互相矛盾。
        // 直接复用带筛选的 service 方法：三条汇总与 calls / count / scanned 全在同一条链上算。
        Map<String, Object> filtered = service.calls(caller(), keyId, limit, Integer.valueOf(0),
                keyword, window, status, minMs);
        int scanned = filtered.get("scanned") instanceof Integer
                ? ((Integer) filtered.get("scanned")).intValue()
                : McpCallCsv.rowCount(filtered);
        // format=summary 导「汇总」（按 key + 按工具的聚合），默认导明细。两个都是单行表头的
        // 纯 CSV——汇总若塞进明细开头，那一行会变成数据，让解析器静默算错。
        boolean summary = "summary".equalsIgnoreCase(format);
        byte[] body = (summary ? McpCallCsv.renderSummary(filtered) : McpCallCsv.render(filtered))
                .getBytes(java.nio.charset.StandardCharsets.UTF_8);
        String fileName = (summary ? "mcp-summary-" : "mcp-calls-") + java.time.format.DateTimeFormatter
                .ofPattern("yyyyMMdd-HHmmss")
                .withZone(java.time.ZoneOffset.UTC)
                .format(java.time.Instant.now()) + ".csv";
        // 导出留痕统一由 service 负责（日志 + 宿主审计 SPI 一处写）：
        // 调用留档记的是客户端调用，而「谁在什么时候导走了哪一批账」是另一件事。
        service.recordExport(caller(), keyId, summary ? "summary" : "detail",
                McpCallFilter.isNoop(keyword, window, status, minMs) ? "none"
                        : ("keyword=" + (keyword == null || keyword.trim().isEmpty() ? "-" : keyword.trim())
                        + ",window=" + (window == null ? "-" : window)
                        + ",status=" + (status == null ? "-" : status)
                        + ",minMs=" + (minMs == null ? "-" : minMs)),
                McpCallCsv.rowCount(filtered), scanned, Boolean.TRUE.equals(filtered.get("truncated")));

        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .header("Content-Disposition", "attachment; filename=\"" + fileName + "\"")
                // 导出文件的**契约版本**：列顺序/段含义变化时，脚本要能判断自己读到的是哪一版。
                // 加列向后兼容不动版本；改列含义或删列**必须 +1**（docs/MCP.md 有同一条规则）。
                .header("X-MCP-Export-Schema", "1")
                .header("X-MCP-Export-Rows", String.valueOf(summary
                        ? McpCallCsv.summaryRowCount(filtered)
                        : McpCallCsv.rowCount(filtered)))
                .header("X-MCP-Export-Scanned", String.valueOf(scanned))
                .header("X-MCP-Export-Filtered", String.valueOf(!McpCallFilter.isNoop(keyword, window, status, minMs)))
                .header("X-MCP-Export-Truncated", String.valueOf(Boolean.TRUE.equals(filtered.get("truncated"))))
                .contentType(org.springframework.http.MediaType.parseMediaType("text/csv;charset=UTF-8"))
                .body(body);
    }

    /**
     * 取回明文（owner 或 ADMIN）。
     *
     * <p>这不是「为了方便」的冗余接口：面板上「复制 key」是高频动作，而明文只在签发时
     * 出现一次的话，用户丢了就得轮换——轮换意味着要改所有已配置的客户端。
     * 认证与回显是两条独立的链（认证只认哈希），所以随时取回并不削弱认证面。
     */
    @GetMapping("/{id}/secret")
    @PreAuthorize("hasAuthority('" + McpKeyPermissions.OVERVIEW + "')")
    public ResponseEntity<Result<Map<String, Object>>> secret(@PathVariable("id") final String id) {
        return ok(new Body() {
            @Override
            public Map<String, Object> get() {
                String secret = service.revealSecret(caller(), id);
                Map<String, Object> body = new LinkedHashMap<String, Object>();
                body.put("id", id);
                body.put("secret", secret);
                body.put("secretSaved", Boolean.TRUE);
                return body;
            }
        });
    }

    /** 签发：明文只在此响应出现一次（{@code secret}），同时给 redacted 快照供面板即时渲染。 */
    @PostMapping
    @PreAuthorize("hasAuthority('" + McpKeyPermissions.KEY_ISSUE + "')")
    public ResponseEntity<Result<Map<String, Object>>> create(
            @RequestBody(required = false) final McpKeySpec spec) {
        return created(new Body() {
            @Override
            public Map<String, Object> get() {
                return issued(service.issue(caller(), spec));
            }
        });
    }

    /** 原地改权限/配额（保留 id、哈希与用量）。 */
    @PutMapping("/{id}")
    @PreAuthorize("hasAuthority('" + McpKeyPermissions.KEY_ISSUE + "')")
    public ResponseEntity<Result<Map<String, Object>>> update(
            @PathVariable("id") final String id,
            @RequestBody(required = false) final McpKeySpec spec) {
        return ok(new Body() {
            @Override
            public Map<String, Object> get() {
                Map<String, Object> body = new LinkedHashMap<String, Object>();
                body.put("key", service.update(caller(), id, spec).redacted());
                return body;
            }
        });
    }

    /**
     * 口径试算（2026-11-21）：对全合成 fixture 跑与签发同一套校验与裁剪，输出
     * 连接行/配置文本的前后对照与逐字段裁决——签发人先看沙盘再落笔。
     *
     * <p>权限复用 {@code infra:mcp:key:issue}：能签 key 的人才能试算口径（试算结果
     * 本身不含真值，但它是签发决策的一半，看台账的 OVERVIEW 不该顺带拿到）。
     * 不读任何真实连接/配置数据，响应仍 no-store（与六个端点同一条缓存纪律）。
     */
    @PostMapping("/scope-preview")
    @PreAuthorize("hasAuthority('" + McpKeyPermissions.KEY_ISSUE + "')")
    public ResponseEntity<Result<Map<String, Object>>> scopePreview(
            @RequestBody(required = false) final McpKeySpec spec) {
        return ok(new Body() {
            @Override
            public Map<String, Object> get() {
                return service.previewScope(spec).toMap();
            }
        });
    }

    /** 轮换：旧明文立即失效，新明文只在此响应出现一次。 */
    @PostMapping("/{id}/rotate")
    @PreAuthorize("hasAuthority('" + McpKeyPermissions.KEY_ISSUE + "')")
    public ResponseEntity<Result<Map<String, Object>>> rotate(@PathVariable("id") final String id) {
        return ok(new Body() {
            @Override
            public Map<String, Object> get() {
                return issued(service.rotate(caller(), id));
            }
        });
    }

    /** 近 N 天用量趋势（PG 覆盖索引直出，支持单 Key 实时联动或全局/本人汇总）。 */
    @GetMapping("/usage-trend")
    @PreAuthorize("hasAuthority('" + McpKeyPermissions.OVERVIEW + "')")
    public ResponseEntity<Result<Map<String, Object>>> usageTrend(
            @RequestParam(value = "keyId", required = false) final String keyId,
            @RequestParam(value = "days", required = false) final Integer days) {
        return ok(new Body() {
            @Override
            public Map<String, Object> get() {
                return service.usageTrendView(caller(), keyId, days);
            }
        });
    }

    /** 浏览器一键在线只读试调：服务端进程内执行 initialize -> tools/list -> infra_session -> infra_connections，绝不返回明文。 */
    @PostMapping("/{id}/live-probe")
    @PreAuthorize("hasAuthority('" + McpKeyPermissions.OVERVIEW + "')")
    public ResponseEntity<Result<Map<String, Object>>> liveProbe(@PathVariable("id") final String id) {
        return ok(new Body() {
            @Override
            public Map<String, Object> get() {
                if (liveProbeService == null) {
                    throw McpKeyException.invalidRequest("当前宿主未启用 MCP 在线试调组件");
                }
                return liveProbeService.liveProbe(caller(), id);
            }
        });
    }

    /** 撤销：不可逆，{@code enabled=false} + {@code revokedAt}。 */
    @PostMapping("/{id}/revoke")
    @PreAuthorize("hasAuthority('" + McpKeyPermissions.KEY_REVOKE + "')")
    public ResponseEntity<Result<Map<String, Object>>> revoke(@PathVariable("id") final String id) {
        return ok(new Body() {
            @Override
            public Map<String, Object> get() {
                Map<String, Object> body = new LinkedHashMap<String, Object>();
                body.put("key", service.revoke(caller(), id).redacted());
                return body;
            }
        });
    }

    // ───────────────────────── 内部 ─────────────────────────

    /** 控制器内部的动作体（Java 8 无 lambda 也照样可读；异常统一由 {@link #failure} 落位）。 */
    private interface Body {
        Map<String, Object> get();
    }

    private ResponseEntity<Result<Map<String, Object>>> ok(Body body) {
        try {
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(Result.ok(body.get()));
        } catch (McpKeyException ex) {
            return failure(ex);
        }
    }

    private ResponseEntity<Result<Map<String, Object>>> created(Body body) {
        try {
            return ResponseEntity.status(HttpStatus.CREATED)
                    .cacheControl(CacheControl.noStore()).body(Result.ok(body.get()));
        } catch (McpKeyException ex) {
            return failure(ex);
        }
    }

    /**
     * 错误落位：HTTP 状态取异常自带的状态（400/401/403/404/409/429），
     * 响应体沿用 {@code Result} 形状，{@code data} 里带稳定 {@code errorCode} 与可照做的报文。
     */
    private ResponseEntity<Result<Map<String, Object>>> failure(McpKeyException ex) {
        Map<String, Object> data = new LinkedHashMap<String, Object>();
        data.put("errorCode", ex.getCode());
        data.put("message", ex.getMessage());
        ResponseEntity.BodyBuilder builder = ResponseEntity.status(ex.getStatus())
                .cacheControl(CacheControl.noStore());
        if (ex.getRetryAfterSeconds() > 0) {
            builder.header("Retry-After", String.valueOf(ex.getRetryAfterSeconds()));
        }
        return builder.body(new Result<Map<String, Object>>(ex.getStatus().value(), ex.getMessage(), data));
    }

    private Map<String, Object> issued(McpKeyService.Issued issued) {
        Map<String, Object> body = new LinkedHashMap<String, Object>();
        body.put("secret", issued.getSecret());
        body.put("key", issued.getRecord().redacted());
        return body;
    }

    private List<Map<String, Object>> redacted(List<McpKeyRecord> records) {
        long now = System.currentTimeMillis();
        List<Map<String, Object>> rows = new ArrayList<Map<String, Object>>();
        for (McpKeyRecord record : records) {
            rows.add(record.redacted(now));
        }
        return rows;
    }

    /** 宿主会话身份 → 密钥面调用者。缺失即 fail-closed：不签、不改、不撤。 */
    private McpKeyService.Caller caller() {
        if (securityContext == null) {
            throw McpKeyException.forbidden("宿主未提供 InfrastructureSecurityContext 实现，无法确认操作人："
                    + "请实现该 SPI（见 README「宿主接入」第 2 步）后再使用密钥面板");
        }
        InfraUser user = securityContext.currentUser();
        if (user == null) {
            throw McpKeyException.unauthorized("未取到宿主登录态：密钥面板要求已登录会话"
                    + "（请确认网关/宿主 Security 放行了 /api/infrastructure/mcp/** 且会话有效）");
        }
        return new McpKeyService.Caller(user.getUsername(), user.getPermissions());
    }
}
