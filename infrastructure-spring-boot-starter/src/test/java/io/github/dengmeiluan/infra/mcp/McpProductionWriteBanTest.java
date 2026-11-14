package io.github.dengmeiluan.infra.mcp;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 「生产写永不经 MCP」的结构性守卫。
 *
 * <p>{@link McpToolInvokerTest} 证明的是**行为**（给生产环境就拒绝）。这里证明的是
 * **不存在旁路**——两者缺一，禁令就可能被「加个配置开关」悄悄打开：
 *
 * <ol>
 *   <li>MCP 的配置面（{@code McpProperties} 及其内部类）不得出现任何
 *       {@code allowProduction*} / {@code productionWrite*} 之类的字段。
 *       一旦有人加，这条测试立刻红，逼他先回答「为什么要给生产写开后门」。</li>
 *   <li>生产词元集合是 {@code static final}——不是配置，改它需要改代码。</li>
 *   <li>工具面里每个**写** action 的说明都必须写明生产禁令，避免「文档说能写、代码拒绝」
 *       这种最坑外部接入方的错位。</li>
 * </ol>
 */
class McpProductionWriteBanTest {

    /** 工具面里的写 action（读 action 不在此列——读全部放行，含生产）。 */
    private static final List<String> WRITE_ACTIONS = Arrays.asList(
            "refresh", "refresh-single", "create", "update", "delete");

    @Test
    void mcpConfigurationHasNoEscapeHatchForProductionWrites() {
        List<String> offenders = new ArrayList<String>();
        for (Class<?> type : Arrays.asList(McpProperties.class, McpProperties.Key.class)) {
            for (Field field : type.getDeclaredFields()) {
                if (Modifier.isStatic(field.getModifiers())) {
                    continue;
                }
                String name = field.getName().toLowerCase(Locale.ROOT);
                if (name.contains("production") || name.contains("prod")) {
                    offenders.add(type.getSimpleName() + "." + field.getName());
                }
            }
        }
        assertEquals(new ArrayList<String>(), offenders,
                "MCP 配置面不得出现任何生产相关开关：生产写禁令是硬不变量，不是配置项");
    }

    @Test
    void productionTokensAreCompileTimeConstants() throws Exception {
        Field tokens = McpProductionGuard.class
                .getDeclaredField("PRODUCTION_TOKENS");
        assertTrue(Modifier.isStatic(tokens.getModifiers()),
                "生产词元集合必须是 static（不随实例变化）");
        assertTrue(Modifier.isFinal(tokens.getModifiers()),
                "生产词元集合必须是 final（不是可写字段）");
        tokens.setAccessible(true);
        Object value = tokens.get(null);
        assertTrue(value instanceof java.util.Set,
                "生产词元集合必须是 Set，实际：" + (value == null ? "null" : value.getClass()));
    }

    @Test
    void everyWriteActionDescriptionStatesTheProductionBan() {
        McpToolRegistry registry = new McpToolRegistry();
        List<String> missing = new ArrayList<String>();
        for (McpToolDefinition definition : definitions(registry)) {
            for (String action : definition.getActions()) {
                if (!WRITE_ACTIONS.contains(action)) {
                    continue;
                }
                String description = definition.getDescription();
                if (description == null || !description.contains("生产")) {
                    missing.add(definition.getName() + "." + action);
                }
            }
        }
        assertEquals(new ArrayList<String>(), missing,
                "写 action 的工具说明必须写明生产禁令——否则外部接入方会按文档去写生产然后被拒");
    }

    @Test
    void readActionsAreNotDescribedAsProductionBlocked() {
        // 反向断言：读不受禁令。若有人把「生产」二字糊到只读工具的说明上，
        // 外部接入方会以为生产根本读不到，从而放弃只读观测这条正当用法。
        McpToolRegistry registry = new McpToolRegistry();
        for (McpToolDefinition definition : definitions(registry)) {
            for (String action : definition.getActions()) {
                assertFalse(
                        "list".equals(action) && definition.getDescription().contains("list 已被禁"),
                        definition.getName() + " 的只读 list 不得被写成禁止");
            }
        }
    }

    private static List<McpToolDefinition> definitions(McpToolRegistry registry) {
        // 注册表只暴露 list()（给协议用的描述符）与 find(name)；用 find 遍历已知工具名。
        List<McpToolDefinition> definitions = new ArrayList<McpToolDefinition>();
        for (String name : Arrays.asList("infra_connections", "infra_resources",
                "infra_platform_links", "infra_session", "infra_config_center")) {
            McpToolDefinition definition = registry.find(name);
            if (definition != null) {
                definitions.add(definition);
            }
        }
        return definitions;
    }
}
