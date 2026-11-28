package io.github.dengmeiluan.infra.catalog;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 「停用来源不参与检索」门禁（2026-11-28）。
 *
 * <p>背景：{@code source-match-rules.<key>.enabled=false} 的注释一直写着「不参与检索，
 * 仍在来源目录可见，标为已停用」，但代码里 {@code isEnabled()} 只被写进 {@code /sources}
 * 的展示字段，<b>检索下推从未读取它</b>——等于承诺了「打标即不匹配」却从未生效。
 * 用户判词「识别到下线就直接打标不再匹配」要的正是这条链路真生效。
 *
 * <p>本门禁锁三件事：显式 disabled 的 key 被剔除；未声明规则的 key 保持参与
 * （不把「没配规则」误读成「停用」）；全都没停用时原样返回同一列表（避免无谓复制）。
 */
class DisabledSourceExcludedFromSearchTest {

    private static InfrastructureSourceMatchRule rule(boolean enabled) {
        InfrastructureSourceMatchRule r = new InfrastructureSourceMatchRule();
        r.setEnabled(enabled);
        return r;
    }

    @Test
    void disabledSourceIsExcludedFromSearch() {
        Map<String, InfrastructureSourceMatchRule> rules = new LinkedHashMap<>();
        rules.put("src-a", rule(true));
        rules.put("src-b", rule(false));

        List<String> effective = InfrastructureResourceLocatorServiceImpl.excludeDisabledSources(
                Arrays.asList("src-a", "src-b"), rules);

        assertEquals(Collections.singletonList("src-a"), effective,
                "显式停用的来源必须被剔除，否则「打标不再匹配」名不副实");
    }

    @Test
    void undeclaredSourceStaysSearchable() {
        // 只给 src-b 声明规则并停用；src-a 没有任何规则——它必须继续参与。
        Map<String, InfrastructureSourceMatchRule> rules = new LinkedHashMap<>();
        rules.put("src-b", rule(false));

        List<String> effective = InfrastructureResourceLocatorServiceImpl.excludeDisabledSources(
                Arrays.asList("src-a", "src-b"), rules);

        assertEquals(Collections.singletonList("src-a"), effective,
                "未声明规则的来源不能被当成停用（否则没配规则就搜不到了）");
    }

    @Test
    void allEnabledReturnsSameListInstance() {
        Map<String, InfrastructureSourceMatchRule> rules = new LinkedHashMap<>();
        rules.put("src-a", rule(true));
        rules.put("src-b", rule(true));
        List<String> keys = Arrays.asList("src-a", "src-b");

        assertSame(keys, InfrastructureResourceLocatorServiceImpl.excludeDisabledSources(keys, rules),
                "无停用时应原样返回，避免每次检索都复制列表");
    }

    @Test
    void noRulesOrEmptyKeysAreNoOps() {
        List<String> keys = Arrays.asList("src-a", "src-b");
        assertSame(keys, InfrastructureResourceLocatorServiceImpl.excludeDisabledSources(keys, null));
        assertSame(keys, InfrastructureResourceLocatorServiceImpl.excludeDisabledSources(
                keys, Collections.<String, InfrastructureSourceMatchRule>emptyMap()));
        List<String> empty = Collections.emptyList();
        Map<String, InfrastructureSourceMatchRule> rules = Collections.singletonMap("src-a", rule(false));
        assertTrue(InfrastructureResourceLocatorServiceImpl.excludeDisabledSources(empty, rules).isEmpty());
    }
}
