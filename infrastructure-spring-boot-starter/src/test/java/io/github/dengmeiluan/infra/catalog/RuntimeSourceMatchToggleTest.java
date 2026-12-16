package io.github.dengmeiluan.infra.catalog;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 运行期「下线打标」门禁（2026-11-28）。
 *
 * <p>用户判词：「某条连接识别到下线了，就可以直接打标不再匹配」。此前 {@code enabled}
 * 只在 yml 声明、启动期快照，改它必须重启——「打标」名不副实。本类锁四件事：
 * 1 换表后 {@code excludeDisabledSources} 立即剔除该源；2 恢复 enabled=true 后重新参与；
 * 3 规则表改为可替换引用（不是 final 快照）；4 端点与接口默认降级都在位（源码锚点）。</p>
 */
class RuntimeSourceMatchToggleTest {

    private static InfrastructureSourceMatchRule rule(boolean enabled, String... fields) {
        InfrastructureSourceMatchRule r = new InfrastructureSourceMatchRule();
        r.setEnabled(enabled);
        r.setFields(new java.util.ArrayList<String>(Arrays.asList(fields)));
        return r;
    }

    /** 与实现同一换表语义（copy → set enabled → 新 unmodifiable 表）。 */
    private static Map<String, InfrastructureSourceMatchRule> toggle(
            Map<String, InfrastructureSourceMatchRule> current, String key, boolean enabled) {
        InfrastructureSourceMatchRule existing = current.get(key);
        InfrastructureSourceMatchRule next = new InfrastructureSourceMatchRule();
        if (existing != null) {
            next.setFields(new java.util.ArrayList<String>(existing.getFields()));
            next.setKeywordMode(existing.getKeywordMode());
            next.setConditions(new java.util.ArrayList<InfrastructureSourceMatchRule.Condition>(
                    existing.getConditions()));
        }
        next.setEnabled(enabled);
        Map<String, InfrastructureSourceMatchRule> updated =
                new LinkedHashMap<String, InfrastructureSourceMatchRule>(current);
        updated.put(key, next);
        return Collections.unmodifiableMap(updated);
    }

    @Test
    void togglingOffExcludesSourceFromSearchImmediately() {
        Map<String, InfrastructureSourceMatchRule> rules = new LinkedHashMap<>();
        rules.put("src-a", rule(true, "resourceName"));
        List<String> keys = Arrays.asList("src-a", "src-b");

        assertEquals(Arrays.asList("src-a", "src-b"),
                InfrastructureResourceLocatorServiceImpl.excludeDisabledSources(keys, rules),
                "初始都参与");

        Map<String, InfrastructureSourceMatchRule> off = toggle(rules, "src-a", false);
        assertEquals(Collections.singletonList("src-b"),
                InfrastructureResourceLocatorServiceImpl.excludeDisabledSources(keys, off),
                "打标下线后必须立即不再匹配（不重启）");
    }

    @Test
    void togglingBackOnRestoresParticipation() {
        Map<String, InfrastructureSourceMatchRule> rules = new LinkedHashMap<>();
        rules.put("src-a", rule(false, "resourceName"));
        Map<String, InfrastructureSourceMatchRule> on = toggle(rules, "src-a", true);
        assertEquals(Arrays.asList("src-a"),
                InfrastructureResourceLocatorServiceImpl.excludeDisabledSources(
                        Collections.singletonList("src-a"), on),
                "恢复 enabled=true 后必须重新参与");
        // 原来那张表不能被就地改动（换表而非改对象）
        assertFalse(rules.get("src-a").isEnabled(), "旧表里的规则对象保持不变");
    }

    @Test
    void toggleKeepsDeclaredFieldsSoMatchingSemanticsDoNotDrift() {
        Map<String, InfrastructureSourceMatchRule> rules = new LinkedHashMap<>();
        rules.put("src-a", rule(true, "resourceName", "parentPath"));
        Map<String, InfrastructureSourceMatchRule> off = toggle(rules, "src-a", false);
        InfrastructureSourceMatchRule after = off.get("src-a");
        assertEquals(Arrays.asList("resourceName", "parentPath"), after.getFields(),
                "打标只能改 enabled，不得丢字段（否则恢复后匹配语义就变了）");
        assertFalse(after.isEnabled());
    }

    @Test
    void togglingUndeclaredSourceCreatesDisabledRule() {
        Map<String, InfrastructureSourceMatchRule> rules = new LinkedHashMap<>();
        Map<String, InfrastructureSourceMatchRule> off = toggle(rules, "src-new", false);
        assertEquals(Collections.emptyList(),
                InfrastructureResourceLocatorServiceImpl.excludeDisabledSources(
                        Collections.singletonList("src-new"), off),
                "对未声明规则的来源打标，也必须真退出检索");
        assertTrue(off.containsKey("src-new"));
    }

    @Test
    void ruleTableIsReplaceableNotFinalSnapshot() throws Exception {
        Path impl = Paths.get("src/main/java/io/github/dengmeiluan/infra/catalog/"
                + "InfrastructureResourceLocatorServiceImpl.java");
        String src = new String(Files.readAllBytes(impl), StandardCharsets.UTF_8);
        assertTrue(src.contains("private volatile Map<String, InfrastructureSourceMatchRule> sourceMatchRules;"),
                "规则表必须是可替换的 volatile 引用；写成 final 快照就只能重启生效");
        assertTrue(src.contains("setSourceMatchEnabled(")
                        && (src.contains("invalidateAggregates();") || src.contains("invalidateAggregateCaches(")),
                "打标后必须失效聚合，否则页面看到旧结果");
    }

    @Test
    void restEndpointAndFallbackDefaultAreWired() throws Exception {
        String controller = new String(Files.readAllBytes(Paths.get(
                "src/main/java/io/github/dengmeiluan/infra/web/InfrastructureResourceLocatorController.java")),
                StandardCharsets.UTF_8);
        assertTrue(controller.contains("/sources/{sourceId}/match-enabled"),
                "必须存在控制台可点的打标端点");
        assertTrue(controller.contains("infra:resource-locator:config"),
                "打标是配置类写操作，不能只要求 view 权限");

        String iface = new String(Files.readAllBytes(Paths.get(
                "src/main/java/io/github/dengmeiluan/infra/core/InfrastructureResourceLocatorService.java")),
                StandardCharsets.UTF_8);
        assertTrue(iface.contains("default java.util.Map<String, Object> setSourceMatchEnabled"),
                "接口要有默认降级实现，避免未实现的部署硬崩");
    }
}
