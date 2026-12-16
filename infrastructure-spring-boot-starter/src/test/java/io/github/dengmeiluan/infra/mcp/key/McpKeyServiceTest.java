package io.github.dengmeiluan.infra.mcp.key;

import io.github.dengmeiluan.infra.mcp.McpProperties;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 密钥生命周期主链：签发 → 认证 → 轮换 → 撤销 → 明文回显。
 *
 * <p>断言的核心不是「接口能调通」，而是三条**只能靠实测确认**的性质：
 * 明文只在签发/轮换响应出现一次、redacted 永不含哈希、轮换让旧明文立刻失效。
 */
class McpKeyServiceTest {

    private static final long T0 = 1_700_000_000_000L;

    private final KeyFixtures.TestClock clock = new KeyFixtures.TestClock(T0);
    private final McpKeyStore store = new InMemoryMcpKeyStore();
    private final McpProperties properties = KeyFixtures.properties();
    private final McpKeyService service = KeyFixtures.service(store, properties, clock);

    @Test
    void issuedPlaintextAuthenticatesAndMatchesStoredHash() {
        McpKeyService.Issued issued = KeyFixtures.issueReadOnly(service, KeyFixtures.operator());

        assertNotNull(issued.getSecret());
        assertTrue(issued.getSecret().startsWith(McpKeyRecord.PLAINTEXT_PREFIX),
                "明文必须以 infra_mcp_ 为前缀，便于日志与误提交扫描识别");
        assertEquals(McpKeyService.sha256Hex(issued.getSecret()), issued.getRecord().getKeyHash(),
                "认证只认 SHA-256(明文)");

        McpKeyRecord authenticated = service.authenticate(issued.getSecret());
        assertNotNull(authenticated, "刚签发的明文必须能认证成功");
        assertEquals(issued.getRecord().getId(), authenticated.getId());
        assertNull(service.authenticate("infra_mcp_wrong"), "错误明文不得命中");
        assertNull(service.authenticate(""), "空明文不得命中");
    }

    /**
     * 一键环境标识（2026-11-24）：签发时圈环境 → 记录/面板回显 → 策略归一（小写）
     * → 后续更新可清空。空白项必须 400（静默丢弃会造成「以为圈了 qa」的作用域错觉）。
     */
    @Test
    void environmentsScopeIsNormalizedEchoedAndClearable() {
        McpKeySpec spec = new McpKeySpec();
        spec.setName("qa-agent");
        spec.setPermissions(new ArrayList<String>(Arrays.asList("infra:connection:view")));
        spec.setEnvironments(new ArrayList<String>(Arrays.asList(" QA ", "uat", "qa")));
        McpKeyService.Issued issued = service.issue(KeyFixtures.operator(), spec);

        assertEquals(Arrays.asList("qa", "uat"), issued.getRecord().getEnvironments(),
                "空白归一 + 去重保序 + 小写");
        Map<String, Object> view = issued.getRecord().redacted();
        assertEquals(Arrays.asList("qa", "uat"), view.get("environments"),
                "面板必须回显（否则用户不知道这把 key 圈了什么）");
        assertEquals(new java.util.LinkedHashSet<String>(Arrays.asList("qa", "uat")),
                McpCredentialPolicy.fromKey(issued.getRecord()).getEnvironments());

        McpKeySpec update = new McpKeySpec();
        update.setEnvironments(new ArrayList<String>());
        McpKeyRecord afterClear = service.update(KeyFixtures.operator(),
                issued.getRecord().getId(), update);
        assertNull(afterClear.getEnvironments(), "空清单 = 清空作用域（回到不限制）");

        McpKeySpec blank = new McpKeySpec();
        blank.setName("bad");
        blank.setPermissions(new ArrayList<String>(Arrays.asList("infra:connection:view")));
        blank.setEnvironments(new ArrayList<String>(Arrays.asList("qa", "   ")));
        assertThrows(McpKeyException.class,
                () -> service.issue(KeyFixtures.operator(), blank),
                "空白项必须 400，不得静默丢弃");
    }

    @Test
    void rotateInvalidatesOldPlaintextAndKeepsPermissionsAndUsage() {
        McpKeyService.Issued issued = KeyFixtures.issueReadOnly(service, KeyFixtures.operator());
        // 先打一次调用，制造「用量」以证明轮换不清零
        service.reserveQuota(service.findById(issued.getRecord().getId()));
        service.recordCall(service.findById(issued.getRecord().getId()), "infra_connections", true, 7L);

        McpKeyService.Issued rotated = service.rotate(KeyFixtures.operator(), issued.getRecord().getId());

        assertEquals(issued.getRecord().getId(), rotated.getRecord().getId(), "轮换保留 id");
        assertTrue(!issued.getSecret().equals(rotated.getSecret()), "轮换必须换明文");
        assertNull(service.authenticate(issued.getSecret()), "旧明文必须立即失效（哈希已被替换）");
        assertNotNull(service.authenticate(rotated.getSecret()), "新明文必须可用");
        assertEquals(issued.getRecord().getPermissions(), rotated.getRecord().getPermissions(),
                "轮换保留权限");
        assertEquals(1L, rotated.getRecord().getRequestCount(), "轮换保留用量");
        assertEquals("infra_connections", rotated.getRecord().getLastTool());
    }

    @Test
    void revokedKeyCanNoLongerAuthenticate() {
        McpKeyService.Issued issued = KeyFixtures.issueReadOnly(service, KeyFixtures.operator());
        assertNotNull(service.authenticate(issued.getSecret()));

        McpKeyRecord revoked = service.revoke(KeyFixtures.operator(), issued.getRecord().getId());

        assertFalse(revoked.isEnabled());
        assertEquals(T0, revoked.getRevokedAt());
        assertNull(service.authenticate(issued.getSecret()), "撤销后必须认证失败（401 的来源）");
        // 重复撤销幂等：revokedAt 不被刷新（第一次发生的时间才是审计事实）
        clock.advance(60_000L);
        assertEquals(T0, service.revoke(KeyFixtures.operator(), issued.getRecord().getId()).getRevokedAt());
    }

    @Test
    void expiredKeyStopsAuthenticating() {
        McpKeySpec spec = new McpKeySpec();
        spec.setName("short-lived");
        spec.setPermissions(Arrays.asList("infra:connection:view"));
        spec.setExpiresInDays(Integer.valueOf(1));
        McpKeyService.Issued issued = service.issue(KeyFixtures.operator(), spec);
        assertNotNull(service.authenticate(issued.getSecret()));

        clock.advance(2L * 86_400_000L);

        assertNull(service.authenticate(issued.getSecret()), "过期后不得认证");
    }

    @Test
    void redactedViewNeverCarriesHashOrSecret() {
        McpKeyService.Issued issued = KeyFixtures.issueReadOnly(service, KeyFixtures.operator());
        Map<String, Object> redacted = service.findById(issued.getRecord().getId())
                .redacted(clock.getAsLong());

        assertFalse(redacted.containsKey("keyHash"), "redacted 不得出现 keyHash");
        assertFalse(redacted.containsKey("secretEncrypted"), "redacted 不得出现密文");
        String rendered = String.valueOf(redacted);
        assertFalse(rendered.contains(issued.getRecord().getKeyHash()), "渲染后的视图里不得出现哈希值");
        assertFalse(rendered.contains(issued.getSecret()), "渲染后的视图里不得出现明文");
        assertEquals(Boolean.TRUE, redacted.get("secretSaved"), "密文已存 → secretSaved=true");
        assertEquals(0L, redacted.get("todayCount"));
        assertNotNull(redacted.get("monthCount"));
        assertEquals(Boolean.FALSE, redacted.get("expired"));
        assertEquals(Boolean.FALSE, redacted.get("revoked"));
        assertEquals(Boolean.FALSE, redacted.get("allowWrite"), "只读权限串 → 派生 allowWrite=false");
    }

    @Test
    void writePermissionWithoutExplicitAllowWriteKeepsWriteGateClosed() {
        McpKeySpec spec = new McpKeySpec();
        spec.setName("writer");
        spec.setPermissions(Arrays.asList("infra:connection:view", "infra:connection:refresh"));
        assertNull(spec.getAllowWrite());
        McpKeyRecord record = service.issue(KeyFixtures.admin(), spec).getRecord();
        assertFalse(record.allowWrite(), "省略 allowWrite 时写权限串不能开启写总闸");
        assertFalse(service.authenticate(service.revealSecret(KeyFixtures.admin(), record.getId())).allowWrite());
    }

    @Test
    void configWritePermissionRequiresExplicitAllowWrite() {
        McpKeySpec spec = new McpKeySpec();
        spec.setName("config-writer");
        spec.setPermissions(Arrays.asList("infra:config:view", "infra:config:write"));
        McpKeyRecord record = service.issue(KeyFixtures.admin(), spec).getRecord();
        assertFalse(record.allowWrite(), "配置写权限同样默认关闭写总闸");
        spec.setAllowWrite(Boolean.TRUE);
        McpKeyRecord explicitWriter = service.issue(KeyFixtures.admin(), spec).getRecord();
        assertTrue(explicitWriter.allowWrite(), "仅显式 allowWrite=true 开启写总闸");
        spec.setAllowWrite(Boolean.FALSE);
        assertFalse(service.issue(KeyFixtures.admin(), spec).getRecord().allowWrite());
        assertTrue(io.github.dengmeiluan.infra.mcp.key.McpKeyPermissions
                .isWritePermission("infra:config:write"));
    }

    @Test
    void revealSecretReturnsTheOriginalPlaintext() {
        McpKeyService.Issued issued = KeyFixtures.issueReadOnly(service, KeyFixtures.operator());
        assertEquals(issued.getSecret(),
                service.revealSecret(KeyFixtures.operator(), issued.getRecord().getId()),
                "密文必须能解回原文（回显链路与认证链路独立）");
    }

    @Test
    void corruptedCiphertextIsConflictNotServerError() {
        McpKeyService.Issued issued = KeyFixtures.issueReadOnly(service, KeyFixtures.operator());
        McpKeyRecord record = service.findById(issued.getRecord().getId());
        record.setSecretEncrypted("v1:bm90LWEtcmVhbC1wYXlsb2Fk");
        store.update(record);

        McpKeyException failure = assertThrows(McpKeyException.class,
                () -> service.revealSecret(KeyFixtures.operator(), record.getId()));
        assertEquals(McpKeyException.SECRET_UNREADABLE, failure.getCode());
        assertEquals(409, failure.getStatus().value(), "密文损坏必须是 409（可预期的运维状态），不是 500");
        assertTrue(failure.getMessage().contains("key-encryption-key"), "报文必须给出修法");
    }

    @Test
    void missingCiphertextReportsSecretNotSaved() {
        McpKeyService.Issued issued = KeyFixtures.issueReadOnly(service, KeyFixtures.operator());
        McpKeyRecord record = service.findById(issued.getRecord().getId());
        record.setSecretEncrypted(null);
        store.update(record);

        McpKeyException failure = assertThrows(McpKeyException.class,
                () -> service.revealSecret(KeyFixtures.operator(), record.getId()));
        assertEquals(McpKeyException.SECRET_NOT_SAVED, failure.getCode());
        assertEquals(409, failure.getStatus().value());
    }

    @Test
    void rotateRejectedAfterRevoke() {
        McpKeyService.Issued issued = KeyFixtures.issueReadOnly(service, KeyFixtures.operator());
        service.revoke(KeyFixtures.operator(), issued.getRecord().getId());

        McpKeyException failure = assertThrows(McpKeyException.class,
                () -> service.rotate(KeyFixtures.operator(), issued.getRecord().getId()));
        assertEquals(McpKeyException.REVOKED, failure.getCode());
        assertEquals(409, failure.getStatus().value());
    }

    @Test
    void nameIsRequired() {
        McpKeySpec spec = new McpKeySpec();
        McpKeyException failure = assertThrows(McpKeyException.class,
                () -> service.issue(KeyFixtures.operator(), spec));
        assertEquals(McpKeyException.INVALID_REQUEST, failure.getCode());
        assertEquals(400, failure.getStatus().value());
    }

    @Test
    void cannotIssueBeyondOwnRoleOrPermissions() {
        McpKeySpec adminRole = new McpKeySpec();
        adminRole.setName("escalate");
        adminRole.setRole("ADMIN");
        McpKeyException roleFailure = assertThrows(McpKeyException.class,
                () -> service.issue(KeyFixtures.operator(), adminRole));
        assertEquals(McpKeyException.ROLE_TOO_HIGH, roleFailure.getCode());
        assertEquals(403, roleFailure.getStatus().value());

        McpKeySpec foreignPermission = new McpKeySpec();
        foreignPermission.setName("grant-more");
        foreignPermission.setPermissions(Arrays.asList("infra:connection:config"));
        McpKeyException permissionFailure = assertThrows(McpKeyException.class,
                () -> service.issue(KeyFixtures.operator(), foreignPermission));
        assertEquals(McpKeyException.FORBIDDEN, permissionFailure.getCode(),
                "不能签发自己都没有的权限串");
    }

    @Test
    void cannotIssueForAnotherOwnerWithoutManageAll() {
        McpKeySpec spec = new McpKeySpec();
        spec.setName("for-bob");
        spec.setOwner(KeyFixtures.OTHER_USER);
        McpKeyException failure = assertThrows(McpKeyException.class,
                () -> service.issue(KeyFixtures.operator(), spec));
        assertEquals(McpKeyException.FORBIDDEN, failure.getCode());
        assertTrue(failure.getMessage().contains(McpKeyPermissions.KEY_MANAGE_ALL));
    }

    @Test
    void adminCanIssueForAnotherOwnerAndSeesAllKeys() {
        McpKeySpec spec = new McpKeySpec();
        spec.setName("for-bob");
        spec.setOwner(KeyFixtures.OTHER_USER);
        spec.setPermissions(Arrays.asList("infra:connection:view"));
        McpKeyService.Issued issued = service.issue(KeyFixtures.admin(), spec);
        assertEquals(KeyFixtures.OTHER_USER, issued.getRecord().getOwner());

        assertEquals(1, service.list(KeyFixtures.admin()).size(), "manage-all 见全部");
        assertEquals(0, service.list(KeyFixtures.operator()).size(), "普通身份只见自己的");
    }

    @Test
    void quotaAboveRoleCapIsRejectedWithTheCapInTheMessage() {
        McpKeySpec spec = new McpKeySpec();
        spec.setName("too-much");
        spec.setPermissions(Arrays.asList("infra:connection:view"));
        spec.setRequestsPerMinute(Integer.valueOf(9999));
        McpKeyException failure = assertThrows(McpKeyException.class,
                () -> service.issue(KeyFixtures.operator(), spec));
        assertEquals(McpKeyException.QUOTA_INVALID, failure.getCode());
        assertEquals(400, failure.getStatus().value());
        assertTrue(failure.getMessage().contains("OPERATOR"), "报文要给出角色档位");
        assertTrue(failure.getMessage().contains("120"), "报文要给出上限值");
    }

    @Test
    void unknownToolInWhitelistIsRejectedWithAvailableTools() {
        McpKeySpec spec = new McpKeySpec();
        spec.setName("bogus-tool");
        spec.setPermissions(Arrays.asList("infra:connection:view"));
        spec.setAllowedTools(new ArrayList<String>(Arrays.asList("infra_nope")));
        McpKeyException failure = assertThrows(McpKeyException.class,
                () -> service.issue(KeyFixtures.operator(), spec));
        assertEquals(McpKeyException.INVALID_REQUEST, failure.getCode());
        assertTrue(failure.getMessage().contains("infra_connections"), "报文要列出可选工具");
    }

    @Test
    void updateKeepsIdHashAndUsage() {
        McpKeyService.Issued issued = KeyFixtures.issueReadOnly(service, KeyFixtures.operator());
        String hashBefore = issued.getRecord().getKeyHash();
        service.reserveQuota(service.findById(issued.getRecord().getId()));

        McpKeySpec spec = new McpKeySpec();
        spec.setName("renamed");
        spec.setRequestsPerMinute(Integer.valueOf(10));
        McpKeyRecord updated = service.update(KeyFixtures.operator(), issued.getRecord().getId(), spec);

        assertEquals("renamed", updated.getName());
        assertEquals(10, updated.getRequestsPerMinute());
        assertEquals(hashBefore, updated.getKeyHash(), "改配额不得换凭据");
        assertEquals(1L, updated.getRequestCount(), "改配额不得清用量");
        assertNotNull(service.authenticate(issued.getSecret()), "改配额后旧明文仍然可用");
    }

    @Test
    void activeKeyLimitPerOwnerIsEnforced() {
        properties.setMaxKeysPerOwner(1);
        KeyFixtures.issueReadOnly(service, KeyFixtures.operator());
        McpKeyException failure = assertThrows(McpKeyException.class,
                () -> KeyFixtures.issueReadOnly(service, KeyFixtures.operator()));
        assertEquals(McpKeyException.KEY_LIMIT, failure.getCode());
        assertEquals(429, failure.getStatus().value());
        assertTrue(failure.getMessage().contains("max-keys-per-owner"), "报文要指出改哪个配置项");
    }

    @Test
    void callsPreviewReportsSourceHonestly() {
        McpKeyService.Issued issued = KeyFixtures.issueReadOnly(service, KeyFixtures.operator());
        service.reserveQuota(service.findById(issued.getRecord().getId()));
        service.recordCall(service.findById(issued.getRecord().getId()), "infra_resources", false, 12L);

        Map<String, Object> view = service.calls(KeyFixtures.operator(), null, Integer.valueOf(10));

        assertEquals("key-recent-calls", view.get("source"),
                "P1 的审计来自 key 记录预览，不是独立审计表——必须如实标注");
        assertEquals(30, view.get("retentionDays"));
        assertEquals(1, view.get("count"));
        // 只有 count 是不够的：面板过去拿它渲染成「共 N 条」，截断会被说成全部。
        assertEquals(10, view.get("limit"), "响应必须带上本次生效的 limit");
        assertEquals(Boolean.FALSE, view.get("truncated"), "1 条 < limit 10，不该标成截断");
        Map<?, ?> call = (Map<?, ?>) ((java.util.List<?>) view.get("calls")).get(0);
        assertEquals("infra_resources", call.get("tool"));
        assertEquals(Boolean.FALSE, call.get("ok"));
    }

    @Test
    void callsPreviewAppliesFiltersButKeepsTruncationAboutTheFetchedWindow() {
        // 筛选下推后有两个数字必须分开表达：
        //   count   = 筛后条数（表格要显示的）
        //   scanned = 筛前扫描行数（「筛选没命中」与「本来没有留档」的唯一区分依据）
        // 而 truncated 继续按取回窗口判定——筛后变少**不代表**账本到头。
        McpKeyService.Issued issued = KeyFixtures.issueReadOnly(service, KeyFixtures.operator());
        service.reserveQuota(service.findById(issued.getRecord().getId()));
        for (int i = 0; i < 40; i += 1) {
            service.recordCall(service.findById(issued.getRecord().getId()),
                    "infra_resources", i % 4 != 0, Long.valueOf(10L + i));
        }

        Map<String, Object> failedOnly = service.calls(KeyFixtures.operator(), null,
                Integer.valueOf(20), Integer.valueOf(0), null, null, "fail", null);
        // 取回的是**最近** 20 条（i = 20..39），其中 i%4==0 的有 20/24/28/32/36 → 5 条失败
        assertEquals(5, failedOnly.get("count"), "最近 20 条里 i%4==0 的是 5 条，筛后只该剩这 5 条");
        assertEquals(20, failedOnly.get("scanned"), "扫描行数必须是筛前的 20");
        assertEquals(Boolean.TRUE, failedOnly.get("filtered"));
        assertEquals(Boolean.TRUE, failedOnly.get("truncated"), "取满 20 条即视为可能还有更多，与筛选无关");
    }

    @Test
    void callsPreviewSummarisesByToolSortedBySlowest() {
        // 「哪条慢得离谱」的下一步一定是「哪个工具慢」。这条带按**最大耗时**倒序，
        // 不是按调用量：调用量大但每次都快的工具排在前面只会挡路。
        McpKeyService.Issued issued = KeyFixtures.issueReadOnly(service, KeyFixtures.operator());
        service.reserveQuota(service.findById(issued.getRecord().getId()));
        service.recordCall(service.findById(issued.getRecord().getId()), "infra_resources", true, 5L);
        service.recordCall(service.findById(issued.getRecord().getId()), "infra_resources", true, 7L);
        service.recordCall(service.findById(issued.getRecord().getId()), "infra_connections", false, 900L);

        Map<String, Object> view = service.calls(KeyFixtures.operator(), null, Integer.valueOf(50));
        @SuppressWarnings("unchecked")
        java.util.List<Map<String, Object>> byTool = (java.util.List<Map<String, Object>>) view.get("byTool");
        assertNotNull(byTool);
        assertEquals(2, byTool.size());
        assertEquals("infra_connections", byTool.get(0).get("tool"), "最慢的工具必须排第一");
        assertEquals(1, byTool.get(0).get("failed"));
        assertEquals(900L, byTool.get(0).get("maxMs"));
        assertEquals("infra_resources", byTool.get(1).get("tool"));
        assertEquals(2, byTool.get(1).get("count"));
        assertEquals(6L, byTool.get(1).get("avgMs"));
    }

    @Test
    void callsPreviewSummarisesByUtcHourWithoutFillingGaps() {
        // 「几点开始慢」：桶按 UTC 整点对齐；**不补齐空小时**——补空柱会被读成
        // 「这些小时有数据且都是 0」，与「空 ≠ 没有」是同一类谎。
        InMemoryMcpKeyStore store = new InMemoryMcpKeyStore();
        KeyFixtures.TestClock clock = new KeyFixtures.TestClock(T0);
        McpKeyService service = KeyFixtures.service(store, clock);
        McpKeyService.Issued issued = KeyFixtures.issueReadOnly(service, KeyFixtures.operator());
        service.reserveQuota(service.findById(issued.getRecord().getId()));

        // 同小时内两条（时钟前进 60s / 再前进 60s），然后跳过一整个小时再来一条
        service.recordCall(service.findById(issued.getRecord().getId()), "infra_resources", true, 10L);
        clock.advance(60_000L);
        service.recordCall(service.findById(issued.getRecord().getId()), "infra_resources", false, 30L);
        clock.advance(2 * 3_600_000L);
        service.recordCall(service.findById(issued.getRecord().getId()), "infra_resources", true, 50L);

        Map<String, Object> view = service.calls(KeyFixtures.operator(), null, Integer.valueOf(50));
        @SuppressWarnings("unchecked")
        java.util.List<Map<String, Object>> byHour = (java.util.List<Map<String, Object>>) view.get("byHour");
        assertNotNull(byHour);
        assertEquals(2, byHour.size(), "只输出出现过的小时，不补空档");
        long hourStart = T0 - (T0 % 3_600_000L);
        assertEquals(Long.valueOf(hourStart), byHour.get(0).get("hour"), "桶按 UTC 整点对齐");
        assertEquals(2, byHour.get(0).get("count"));
        assertEquals(1, byHour.get(0).get("failed"));
        assertEquals(20L, byHour.get(0).get("avgMs"));
        assertEquals(30L, byHour.get(0).get("maxMs"));
        assertEquals(Long.valueOf(hourStart + 3_600_000L * 2), byHour.get(1).get("hour"), "升序，第二个桶是隔了一小时的那个");
    }

    @Test
    void exportAuditGoesToHostAuditLoggerWithItsOwnAction() {
        // 导出留痕不只写日志文件，还要进宿主的审计 SPI。
        // 但**不能混进 tools/call 审计**：调用审计记「客户端调了什么」，
        // 导出记「人把哪一批账拿走了」——主体与用途都不同，混在一起按 action 过滤就会漏。
        java.util.List<io.github.dengmeiluan.infra.spi.InfraAuditEvent> events = new java.util.ArrayList<>();
        InMemoryMcpKeyStore store = new InMemoryMcpKeyStore();
        McpKeyService service = new McpKeyService(
                KeyFixtures.properties(), store,
                new McpSecretCipher(KeyFixtures.properties().getKeyEncryptionKey()),
                KeyFixtures.registry(),
                events::add,
                new KeyFixtures.TestClock(T0));

        service.recordExport(KeyFixtures.operator(), "kb-1", "summary",
                "keyword=-,window=24h,status=fail,minMs=500", 3, 40, true);

        assertEquals(1, events.size(), "必须发出且只发出一条审计事件");
        io.github.dengmeiluan.infra.spi.InfraAuditEvent event = events.get(0);
        assertEquals("infrastructure-mcp-key", event.getModule());
        assertEquals("export", event.getAction(), "导出要有自己的 action，不混进工具调用");
        assertEquals("INTERNAL", event.getMethod(), "导出是控制台动作，不是 MCP 协议调用");
        assertTrue(event.isSuccess());
        // resource 是 SAFE-12 摘要：只留范围与条数，不含秘钥/换行
        assertTrue(event.getResource().contains("format=summary"));
        assertTrue(event.getResource().contains("rows=3"));
        assertTrue(event.getResource().contains("scanned=40"));
        assertFalse(event.getResource().contains("\n"), "resource 不能有换行（SAFE-12）");
    }

    @Test
    void callsPreviewDoesNotFilterWhenNoFilterGiven() {
        McpKeyService.Issued issued = KeyFixtures.issueReadOnly(service, KeyFixtures.operator());
        service.reserveQuota(service.findById(issued.getRecord().getId()));
        service.recordCall(service.findById(issued.getRecord().getId()), "infra_resources", true, 10L);

        Map<String, Object> view = service.calls(KeyFixtures.operator(), null,
                Integer.valueOf(10), Integer.valueOf(0), null, "all", "all", null);
        assertEquals(Boolean.FALSE, view.get("filtered"), "没给筛选时不该声称筛过");
    }

    @Test
    void callsPreviewSummarisesByKeyWithinTheWindow() {
        // 面板把「哪把 key 打得最多、失败几次、最慢多少」当第一眼判断依据。
        // 这份聚合必须在服务端算：放前端就是第二套统计口径，一旦与截断/窗口不一致，
        // 两个数字会互相矛盾。
        McpKeyService.Issued issued = KeyFixtures.issueReadOnly(service, KeyFixtures.operator());
        service.reserveQuota(service.findById(issued.getRecord().getId()));
        service.recordCall(service.findById(issued.getRecord().getId()), "infra_resources", true, 10L);
        service.recordCall(service.findById(issued.getRecord().getId()), "infra_resources", false, 30L);

        Map<String, Object> view = service.calls(KeyFixtures.operator(), null, Integer.valueOf(50));
        assertEquals("window", view.get("byKeyScope"), "口径必须写明：统计的是本次取回的行，不是全量账本");

        @SuppressWarnings("unchecked")
        java.util.List<Map<String, Object>> byKey = (java.util.List<Map<String, Object>>) view.get("byKey");
        assertNotNull(byKey);
        assertEquals(1, byKey.size());
        Map<String, Object> bucket = byKey.get(0);
        assertEquals(2, bucket.get("count"));
        assertEquals(1, bucket.get("failed"));
        assertEquals(20L, bucket.get("avgMs"));
        assertEquals(30L, bucket.get("maxMs"));
    }

    @Test
    void callsPreviewHonoursOffsetSoOlderPagesAreReachable() {
        // 只有 limit 时，更早的留档翻不到——提示条只能建议「收窄筛选」。
        // offset 让「加载更早」成为可能，且第二页必须真的更旧。
        McpKeyService.Issued issued = KeyFixtures.issueReadOnly(service, KeyFixtures.operator());
        service.reserveQuota(service.findById(issued.getRecord().getId()));
        for (int i = 0; i < 5; i++) {
            service.recordCall(service.findById(issued.getRecord().getId()), "infra_resources", true, 1L + i);
        }

        Map<String, Object> first = service.calls(KeyFixtures.operator(), null, Integer.valueOf(2), Integer.valueOf(0));
        Map<String, Object> second = service.calls(KeyFixtures.operator(), null, Integer.valueOf(2), Integer.valueOf(2));

        assertEquals(2, first.get("count"));
        assertEquals(0, first.get("offset"));
        assertEquals(2, second.get("count"));
        assertEquals(2, second.get("offset"));
        // 只断言「offset 被如实回显、页大小受 limit 约束」。
        // 「第二页比第一页更旧」不在这一层断言：P1 回落路径的行来自 key 记录的
        // recentCalls，测试时钟固定时所有行 at 相同，排序就不再有意义——
        // 真正的排序 + offset 语义由 McpCallAuditStoreTest 在两档存储上覆盖。
        assertEquals(Integer.valueOf(2), second.get("limit"));
    }

    @Test
    void callsPreviewFlagsTruncationWhenItFillsTheLimit() {
        // 恰好取满即视为**可能还有更多**：宁可多说一句，也不要让运维以为翻到底就是全部。
        McpKeyService.Issued issued = KeyFixtures.issueReadOnly(service, KeyFixtures.operator());
        service.reserveQuota(service.findById(issued.getRecord().getId()));
        for (int i = 0; i < 3; i++) {
            service.recordCall(service.findById(issued.getRecord().getId()), "infra_resources", true, 5L);
        }

        Map<String, Object> view = service.calls(KeyFixtures.operator(), null, Integer.valueOf(2));

        assertEquals(2, view.get("count"), "limit 2 只该回 2 条");
        assertEquals(2, view.get("limit"));
        assertEquals(Boolean.TRUE, view.get("truncated"), "取满 limit 必须标成可能还有更多");
    }

    @Test
    void callsForAnotherOwnersKeyIsForbidden() {
        McpKeyService.Issued issued = KeyFixtures.issueReadOnly(service, KeyFixtures.operator());
        McpKeyException failure = assertThrows(McpKeyException.class,
                () -> service.calls(KeyFixtures.otherOperator(), issued.getRecord().getId(), null));
        assertEquals(McpKeyException.FORBIDDEN, failure.getCode());
    }

    @Test
    void unknownIdIsNotFound() {
        McpKeyException failure = assertThrows(McpKeyException.class,
                () -> service.revoke(KeyFixtures.operator(), "nope"));
        assertEquals(McpKeyException.NOT_FOUND, failure.getCode());
        assertEquals(404, failure.getStatus().value());
    }

    @Test
    void auditRetainsThirtyEntriesAndDailyCountsAreBounded() {
        McpKeyService.Issued issued = KeyFixtures.issueReadOnly(service, KeyFixtures.operator());
        for (int index = 0; index < 40; index++) {
            McpKeySpec spec = new McpKeySpec();
            spec.setName("rename-" + index);
            service.update(KeyFixtures.operator(), issued.getRecord().getId(), spec);
        }
        java.util.List<Map<String, Object>> auditLog =
                service.findById(issued.getRecord().getId()).getAuditLog();
        assertEquals(30, auditLog.size(), "auditLog 只保留最近 30 条");
        assertEquals("update", auditLog.get(auditLog.size() - 1).get("action"));
    }

    @Test
    void auditRetentionBelowSevenDaysIsClamped() {
        properties.setAuditRetentionDays(1);
        assertEquals(7, properties.getAuditRetentionDays(), "最低 7 天：低于 7 夹到 7 而不是照配置丢审计");
    }

    // ───────────── 2026-11-22：allowedTools 条目的 action 级形态校验 ─────────────
    // 条目两种形态：「工具名」= 全部 action；「工具名:动作名」= 仅该 action。
    // 拼错工具名/动作名必须当场 400——静默落一条永远命不中的条目，签发人会以为已经收窄。

    private static McpKeySpec specWithTools(String name, String... allowedTools) {
        McpKeySpec spec = new McpKeySpec();
        spec.setName(name);
        spec.setPermissions(Arrays.asList("infra:connection:view"));
        spec.setAllowedTools(Arrays.asList(allowedTools));
        return spec;
    }

    @Test
    void issueAcceptsToolActionEntriesAndKeepsWireForm() {
        McpKeyService.Issued issued = service.issue(KeyFixtures.operator(),
                specWithTools("action-scoped", "infra_session", "infra_connections:get"));
        assertEquals(Arrays.asList("infra_session", "infra_connections:get"),
                issued.getRecord().getAllowedTools(),
                "合法条目原样落库（wire 形态即存储形态，运行期解析单点在 McpPrincipal）");
    }

    @Test
    void issueRejectsUnknownToolNameInActionEntry() {
        McpKeyException ex = assertThrows(McpKeyException.class, () -> service.issue(
                KeyFixtures.operator(), specWithTools("typo-tool", "infra_connection:get")));
        assertEquals(400, ex.getStatus().value());
        assertTrue(ex.getMessage().contains("infra_connection:get"), "报文回显拼错的条目：" + ex.getMessage());
        assertTrue(ex.getMessage().contains("可用工具是"), "报文带可用工具全集：" + ex.getMessage());
        assertTrue(ex.getMessage().contains("工具名:动作名"), "报文带合法形态说明：" + ex.getMessage());
    }

    @Test
    void issueRejectsUnknownActionNameInActionEntry() {
        McpKeyException ex = assertThrows(McpKeyException.class, () -> service.issue(
                KeyFixtures.operator(), specWithTools("typo-action", "infra_connections:destory")));
        assertEquals(400, ex.getStatus().value());
        assertTrue(ex.getMessage().contains("destory"), "报文回显拼错的动作名：" + ex.getMessage());
        assertTrue(ex.getMessage().contains("动作集"), "报文带该工具的合法动作集：" + ex.getMessage());
        assertTrue(ex.getMessage().contains("list"), "合法动作集要真列出来（list 在 infra_connections 动作集里）："
                + ex.getMessage());
    }

    @Test
    void issueRejectsMalformedActionEntryShapes() {
        // 冒号后为空 / 双冒号：都不是合法形态，400 而不是静默落成「永不命中的死条目」
        for (String malformed : new String[] { "infra_connections:", "infra_connections:get:x" }) {
            McpKeyException ex = assertThrows(McpKeyException.class, () -> service.issue(
                    KeyFixtures.operator(), specWithTools("bad-" + malformed, malformed)));
            assertEquals(400, ex.getStatus().value(), malformed + " 必须被拒");
            assertTrue(ex.getMessage().contains("工具名:动作名"),
                    "报文带合法形态说明：" + ex.getMessage());
        }
    }
}
