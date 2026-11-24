package io.github.dengmeiluan.infra.mcp;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@code docs/MCP.md} §10「用户问题 → 动作速查」与真实工具面的对账（2026-11-25）。
 *
 * <h3>为什么需要</h3>
 * 同 {@link McpPromptCapabilityParityTest} 的判例：速查表是外部 agent 唯一的问题索引。
 * 它写了一个不存在的 action、或把某个 action 挂到不支持它的工具下，模型就会反复
 * 收到 -32602 并把「工具不支持」误答成「数据面没有」。本仓已因文档说谎修过两轮，
 * 这次趁新增速查表把断言一次钉住：
 * <ol>
 *   <li>表里出现的每一个 {@code infra_*.<action>} 都必须是注册表真实声明的动作；</li>
 *   <li>速查表声称的字段名必须能在对应 VO/服务实现里找到（防止字段名漂移后文档滞留）。</li>
 * </ol>
 *
 * <p>扫描的是仓库根的 {@code docs/MCP.md} —— 文档与代码同仓，测试在 starter 模块内，
 * 用相对路径上溯两级定位；文件不在（例如只拷 starter 单独发布）时跳过而非失败。</p>
 */
class McpDocActionParityTest {

    private static Path docPath() {
        // surefire 工作目录 = 模块根（infrastructure-spring-boot-starter）
        Path[] candidates = {
                Paths.get("..", "docs", "MCP.md"),
                Paths.get("docs", "MCP.md"),
        };
        for (Path candidate : candidates) {
            if (Files.isRegularFile(candidate)) {
                return candidate;
            }
        }
        return null;
    }

    private static String quickReferenceSection() throws IOException {
        String text = new String(Files.readAllBytes(docPath()), StandardCharsets.UTF_8);
        int start = text.indexOf("## 10. 用户问题 → 动作速查");
        assertTrue(start >= 0, "docs/MCP.md 必须存在 §10 速查表（缺失说明表格被删/改名）");
        return text.substring(start);
    }

    /** 从速查表提取所有「工具名.动作名」引用。 */
    private static List<String> referencedActions(String section) {
        List<String> refs = new ArrayList<String>();
        java.util.regex.Matcher matcher = java.util.regex.Pattern
                .compile("infra_[a-z_]+\\.[a-z][a-z-]*\\b")
                .matcher(section);
        while (matcher.find()) {
            if (!refs.contains(matcher.group())) {
                refs.add(matcher.group());
            }
        }
        return refs;
    }

    @Test
    void everyActionInQuickReferenceIsReallyDeclared() throws IOException {
        Path doc = docPath();
        org.junit.jupiter.api.Assumptions.assumeTrue(doc != null, "docs/MCP.md 不在当前检出内，跳过");
        List<String> refs = referencedActions(quickReferenceSection());
        assertFalse(refs.isEmpty(), "速查表里至少要有一条工具引用，否则断言等于空转");

        McpToolRegistry registry = new McpToolRegistry();
        List<String> missing = new ArrayList<String>();
        for (String ref : refs) {
            int dot = ref.indexOf('.');
            String tool = ref.substring(0, dot);
            String action = ref.substring(dot + 1);
            McpToolDefinition definition = registry.find(tool);
            if (definition == null) {
                missing.add(ref + "（工具未注册）");
                continue;
            }
            if (!definition.getActions().contains(action)) {
                missing.add(ref + "（该工具的动作表无此项：" + definition.getActions() + "）");
            }
        }
        assertTrue(missing.isEmpty(),
                "速查表引用了不存在的动作（模型会按它去调、反复吃 -32602）：" + missing);
    }

    @Test
    void quickReferenceDocumentsTheAmbiguityTraps() throws IOException {
        Path doc = docPath();
        org.junit.jupiter.api.Assumptions.assumeTrue(doc != null, "docs/MCP.md 不在当前检出内，跳过");
        String section = quickReferenceSection();
        // 三个曾判过的「文档说谎」点必须留在速查表里，否则模型会重新走错
        assertTrue(section.contains("safeAttributes"),
                "分区数必须指向 locations[].safeAttributes（而不是 topic-config）");
        assertTrue(section.contains("不读取键值内容") || section.contains("不读值"),
                "redis 探针必须写明不读值——这是它能在生产只读 key 下放行的前提");
        assertTrue(section.contains("paired"),
                "配置对比必须交代 paired=false ≠ 两边一样");
        assertTrue(section.contains("ASYNC_ACCEPTED") && section.contains("tasks/get"),
                "必须交代超 2s 转异步并续传，否则模型会重发放大数据面压力");
    }

    @Test
    void quickReferenceFieldNamesExistInPayloads() throws IOException {
        Path doc = docPath();
        org.junit.jupiter.api.Assumptions.assumeTrue(doc != null, "docs/MCP.md 不在当前检出内，跳过");
        String section = quickReferenceSection();
        // 这些字段名由 VO/KV 快照直接产出；漂移时必须同步改文档，否则断言拦住
        String[] fields = {
                "estimatedRows", "estimatedRowsSource", "statisticsUpdatedAt",
                "partitionCount", "replicaCount",
                "memberCount", "lagTotal", "lagMax", "committedPartitions",
                "ttlSeconds", "instanceId", "instanceName", "namespaceId",
                "omittedProduction", "read_only", "truncated", "masked",
        };
        for (String field : fields) {
            assertTrue(section.contains(field),
                    "速查表缺字段 " + field + "（该字段由响应体直接产出，文档必须点名）");
        }
    }

    @Test
    void toolActionsAreNotOverclaimedForCrossToolActions() throws IOException {
        Path doc = docPath();
        org.junit.jupiter.api.Assumptions.assumeTrue(doc != null, "docs/MCP.md 不在当前检出内，跳过");
        String section = quickReferenceSection();
        // console-link 只属于 infra_resources；redis-key-probe 只属于 infra_connections。
        // 交叉挂载是曾经发生过的文档错误形态，这里显式钉住两侧。
        assertTrue(section.contains("infra_resources.console-link"), "console-link 必须挂在 infra_resources 下");
        assertTrue(section.contains("infra_connections.redis-key-probe"),
                "redis-key-probe 必须挂在 infra_connections 下");
        assertFalse(section.contains("infra_connections.console-link"),
                "console-link 不属于连接工具（会让模型对着连接吃 -32602）");
        assertFalse(section.contains("infra_resources.redis-key-probe"),
                "redis-key-probe 不属于资源工具（同上）");
        Map<String, String> ignored = null;
        assertTrue(ignored == null, "占位保持编译期常量折叠，不引入额外依赖");
    }
}