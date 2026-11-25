package io.github.dengmeiluan.infra.mcp;

import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 提示词「导引」与真实能力的一致性守卫（2026-11-24）。
 *
 * <h3>为什么需要</h3>
 * 提示词是模型唯一的操作手册。它写错一处，模型就会去调错的 action、或者以为能力不存在——
 * 本仓已经踩过两次：
 * <ol>
 *   <li>曾写「TOPIC 的分区数用 topic-config」——实际在 {@code get} 的
 *       {@code locations[].safeAttributes.partitionCount}；</li>
 *   <li>曾写「生产 Redis 探测会 POLICY_BLOCKED」——实际已放行只读探测（不读值）。</li>
 * </ol>
 * 这两条都不是代码缺陷，而是**文档说谎**，只有靠断言才能钉住。
 */
class McpPromptCapabilityParityTest {

    private static String dataMetadataPrompt() {
        Map<String, Object> args = new LinkedHashMap<String, Object>();
        args.put("resource", "quote_trade_order");
        Map<String, Object> result = McpPromptRegistry.get(
                McpPromptRegistry.INSPECT_METADATA, args);
        Object messages = result == null ? null : result.get("messages");
        String text = String.valueOf(messages);
        assertFalse(text.equals("null"), "提示词 get 必须返回 messages");
        return text;
    }

    @Test
    void topicPartitionCountPointsToSafeAttributesNotTopicConfig() {
        String text = dataMetadataPrompt();
        assertTrue(text.contains("safeAttributes"),
                "分区数必须指向 get 的 locations[].safeAttributes（topic-config 里没有）");
        assertTrue(text.contains("partitionCount"),
                "必须点名 partitionCount 字段名，否则模型会去猜");
    }

    @Test
    void topicConsumersPointToDetailPanelsSection() {
        String text = dataMetadataPrompt();
        assertTrue(text.contains("detail-panels"),
                "该 topic 的全部关联消费组必须指向 detail-panels 的「关联消费组」段");
        assertTrue(text.contains("关联消费组"),
                "必须点名段落名，否则模型只会在 configs 里找");
        // 截断语义必须交代：没命中不等于没有（50 组上限）
        assertTrue(text.contains("50") && text.contains("截断"),
                "必须交代 50 组上限与截断说明——否则「没列全」会被读成「没有」");
    }

    @Test
    void redisProbePromptMatchesProductionReadOnlyPolicy() {
        String text = dataMetadataPrompt();
        // 当前策略：生产只读放行、值永不读取；只有未知环境才 BLOCKED
        assertTrue(text.contains("不读取键值内容"),
                "必须写明不读值——这是生产放行的前提");
        assertFalse(text.contains("生产连接会返回 POLICY_BLOCKED"),
                "提示词仍写着「生产必 BLOCKED」，与已放行的策略矛盾（文档说谎）");
        assertTrue(text.contains("环境空白") || text.contains("未知"),
                "必须说明只有未知环境才 fail-closed");
    }

    /**
     * 生产导出授权（2026-11-24 v3.30）：提示词必须说「导出不是写、文件不含密码、生产行只读」，
     * 且点明三层限制与 MCP 默认只出测试域。否则模型会把「不能写」误推广成「拿不到坐标」
     * ——本仓已判过的「文档说谎」类（见类注释两条前例）。
     */
    @Test
    void exportToDbxPromptMatchesAuthorizationModel() {
        Map<String, Object> args = new LinkedHashMap<String, Object>();
        args.put("scope", "all");
        Map<String, Object> result = McpPromptRegistry.get(
                McpPromptRegistry.EXPORT_TO_DBX, args);
        String text = String.valueOf(result == null ? null : result.get("messages"));
        assertFalse(text.equals("null"), "提示词 get 必须返回 messages");
        assertTrue(text.contains("不含密码"), "必须写明文件永不含密码");
        assertTrue(text.contains("read_only"), "必须写明生产行标只读（DBX 侧写入被拦）");
        assertTrue(text.contains("infra:connection:export-production"), "必须点名超管权限串");
        assertTrue(text.contains("allowed-cidrs"), "必须点名来源网段限制");
        assertTrue(text.contains("签名"), "必须点名机器签名这一层");
        assertTrue(text.contains("exportToken"), "必须告诉模型 MCP 侧拿生产要一次性令牌");
        assertTrue(text.contains("non-production"), "必须指出仅测试域的免授权路径");
        assertFalse(text.contains("生产一律禁止") || text.contains("生产导出被代码硬禁"),
                "不得把只读导出说成代码硬禁（那是写动作的语义）");
    }

    @Test
    void productionRiskPromptDistinguishesExportFromWrite() {
        Map<String, Object> args = new LinkedHashMap<String, Object>();
        args.put("tool", "infra_connections");
        args.put("action", "dbx-config");
        args.put("target", "订单库");
        String text = String.valueOf(McpPromptRegistry.get(
                McpPromptRegistry.PRODUCTION_RISK, args).get("messages"));
        assertTrue(text.contains("infra_export_connections_to_dbx"),
                "评估生产风险时必须把只读导出指向正确提示词，而不是一律硬禁");
        assertTrue(text.contains("只读导出"), "必须显式区分只读导出与写动作");
    }

    /**
     * 清册导引（2026-11-25）：必须指向 census 与三态语义，并明说「不要逐条 related」。
     * 这是用户「逐连接核对资源是否正常生成」那条诉求的唯一操作手册。
     */
    @Test
    void inventoryPromptPointsToCensusAndThreeStates() {
        Map<String, Object> args = new LinkedHashMap<String, Object>();
        args.put("environment", "qa");
        Map<String, Object> result = McpPromptRegistry.get(
                McpPromptRegistry.CONNECTION_INVENTORY, args);
        String text = String.valueOf(result == null ? null : result.get("messages"));
        assertTrue(text.contains("census"), "必须指向 infra_connections.census");
        assertTrue(text.contains("environments=[\"qa\"]"), "显式环境必须透传到参数示例");
        assertTrue(text.contains("UNKNOWN") && text.contains("不是 0"), "必须钉住 UNKNOWN≠0");
        assertTrue(text.contains("unknownByProduct"), "必须点名 unknownByProduct 分布");
        assertTrue(text.contains("不要") && text.contains("related"), "必须劝阻逐条 related");
        assertTrue(text.contains("reachable"), "必须交代可达三态");
    }

    /**
     * 新鲜度导引（2.0.166）：必须先看 census.freshness 再 refresh-stale.dryRun，最后才 confirm，
     * 且钉住 neverScanned≠刚扫过、生产硬禁、异步可取消。
     */
    @Test
    void freshnessPromptChainsCensusPlanExecuteAndBansProduction() {
        Map<String, Object> args = new LinkedHashMap<String, Object>();
        args.put("environment", "qa");
        args.put("olderThanSeconds", "3600");
        String text = String.valueOf(McpPromptRegistry.get(
                McpPromptRegistry.METADATA_FRESHNESS, args).get("messages"));
        assertTrue(text.contains("census") && text.contains("summary.freshness"),
                "必须先看 census 的 freshness 汇总");
        assertTrue(text.contains("dryRun=true"), "必须先 dryRun 拿计划再执行");
        assertTrue(text.contains("confirm=true"), "执行必须 confirm=true");
        assertTrue(text.contains("environments=[\"qa\"]") && text.contains("3600"),
                "环境与窗口参数必须透传");
        assertTrue(text.contains("neverScanned") && text.contains("刚扫过"),
                "必须钉住 neverScanned≠刚扫过");
        assertTrue(text.contains("-32003") && text.contains("prod"),
                "必须写明 prod 拒绝码");
        assertTrue(text.contains("ASYNC_ACCEPTED") && text.contains("cancelled"),
                "必须交代 >2s 异步与可取消");
        assertTrue(text.contains("stale-refresh-enabled") && text.contains("resource-catalog.enabled"),
                "必须能区分「数据旧」与「扫描没开」");
    }

    @Test
    void promptsAreParameterizedSoMissingArgsDoNotThrow() {
        // 空参数不得抛（提示词缺参只是「不具体」，与工具缺参必失败是两回事）
        Map<String, Object> empty = Collections.emptyMap();
        for (String name : new String[]{
                McpPromptRegistry.INSPECT_METADATA,
                McpPromptRegistry.WHERE_AVAILABLE,
                McpPromptRegistry.COMPARE_ENVIRONMENTS,
                McpPromptRegistry.PRODUCTION_RISK,
                McpPromptRegistry.TROUBLESHOOT_CONNECTION,
                McpPromptRegistry.LOCATE_RESOURCE,
                McpPromptRegistry.EXPORT_TO_DBX,
                McpPromptRegistry.CONNECTION_INVENTORY,
                McpPromptRegistry.METADATA_FRESHNESS}) {
            assertTrue(McpPromptRegistry.get(name, empty) != null, name + " 缺参时不应返回 null");
        }
    }
}
