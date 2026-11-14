package io.github.dengmeiluan.e2e.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionService;
import io.github.dengmeiluan.infra.core.InfrastructureResourceLocatorService;
import io.github.dengmeiluan.infra.platform.InfrastructurePlatformLinkService;
import io.github.dengmeiluan.infra.spi.InfrastructureAuditLogger;
import io.github.dengmeiluan.infra.spi.NoOpInfrastructureAuditLogger;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * **生产写禁令的端到端证据**（2026-11-14）。
 *
 * <h3>为什么单测不够</h3>
 * {@code McpToolInvokerTest} 直接调 invoker，证明的是「护栏类在这个方法上会拒绝」。
 * 但红线是**「生产写权限绝对不可以通过 MCP 暴露」**——那是一条关于
 * **外部 AI 客户端真的发一个 HTTP 请求时会发生什么**的承诺。中间还隔着：
 * Bearer 认证 → JSON-RPC 解析 → 工具分发 → action 路由 → 护栏判定 → 错误码映射。
 * 任何一层出问题，单测都不会红。
 *
 * <h3>为什么放在 e2e.mcp 而不是 infra.mcp</h3>
 * 这个测试带一个 {@code @SpringBootConfiguration} 夹具。放在 {@code io.github.dengmeiluan.infra.mcp}
 * 下时，**同包其它测试**的 {@code @SpringBootTest} 默认组件扫描会把夹具扫进它们的上下文，
 * 于是夹具的 {@code objectMapper} Bean 与既有 Bean 名冲突——**19 个无关测试一夜全红**（实测）。
 * 放到扫描范围之外的独立包，夹具只被本测试用 {@link SpringApplicationBuilder} 显式指定。
 *
 * <h3>本测试真的起 Tomcat、真的发 HTTP</h3>
 * 随机端口 + {@link HttpURLConnection}（Java 8 自带，不引新依赖）。
 * **不写库、不连 Nacos**：三个服务层给 mock，验证的是**准入判定链路**而不是数据面效果。
 *
 * <h3>五条断言（含一条反向对照）</h3>
 * <ol>
 *   <li>生产环境 refresh → 被拒，且错误文本提到「生产」（可解释）；</li>
 *   <li>不传 environments（= 全环境含生产）→ 被拒；</li>
 *   <li>**反向对照**：qa 环境的 refresh 不会被生产禁令拦下——证明拒绝是精准的，
 *       不是「所有写都拒」的懒办法；</li>
 *   <li>只读 key 写 → 拒；</li>
 *   <li>只读 key 读 → 通（读是允许的，含生产只读观测）。</li>
 * </ol>
 */
class McpProductionWriteE2ETest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String WRITER = "e2e-writer-token";
    private static final String READER = "e2e-reader-token";

    /** 最小宿主：只开 MCP 自动配置；服务层用 mock，不碰数据面。 */
    @SpringBootConfiguration
    @EnableAutoConfiguration
    static class Harness {
        @Bean
        ObjectMapper objectMapper() {
            return new ObjectMapper();
        }

        @Bean
        InfrastructureAuditLogger auditLogger() {
            return new NoOpInfrastructureAuditLogger();
        }

        @Bean
        InfrastructurePlatformLinkService platformLinkService() {
            return mock(InfrastructurePlatformLinkService.class);
        }

        @Bean
        InfrastructureConnectionService connectionService() {
            return mock(InfrastructureConnectionService.class);
        }

        @Bean
        InfrastructureResourceLocatorService resourceLocatorService() {
            return mock(InfrastructureResourceLocatorService.class);
        }
    }

    /** 一次 HTTP 往返的结果。 */
    static final class Result {
        final int status;
        final String body;

        Result(int status, String body) {
            this.status = status;
            this.body = body;
        }

        JsonNode json() {
            try {
                return JSON.readTree(body);
            } catch (Exception ex) {
                throw new AssertionError("响应不是 JSON：" + body, ex);
            }
        }
    }

    private interface ServerBody {
        void run(String baseUrl) throws Exception;
    }

    /** 起一个真实 servlet 容器，跑完即关。 */
    private static void withServer(ServerBody body) throws Exception {
        ConfigurableApplicationContext context = new SpringApplicationBuilder(Harness.class)
                .properties(
                        "server.port=0",
                        // 关掉整个 starter 的装配，只留 MCP 端点——本测试不验证数据面
                        "infrastructure.enabled=false",
                        "infrastructure.mcp.enabled=true",
                        "spring.main.banner-mode=off",
                        "logging.level.root=WARN",
                        "infrastructure.mcp.keys[0].name=writer",
                        "infrastructure.mcp.keys[0].token=" + WRITER,
                        "infrastructure.mcp.keys[0].allow-write=true",
                        "infrastructure.mcp.keys[0].permissions[0]=infra:connection:view",
                        "infrastructure.mcp.keys[0].permissions[1]=infra:connection:config",
                        "infrastructure.mcp.keys[0].permissions[2]=infra:connection:refresh",
                        "infrastructure.mcp.keys[0].permissions[3]=infra:resource-locator:view",
                        "infrastructure.mcp.keys[0].permissions[4]=infra:resource-locator:config",
                        "infrastructure.mcp.keys[1].name=reader",
                        "infrastructure.mcp.keys[1].token=" + READER,
                        "infrastructure.mcp.keys[1].allow-write=false",
                        "infrastructure.mcp.keys[1].permissions[0]=infra:connection:view",
                        "infrastructure.mcp.keys[1].permissions[1]=infra:resource-locator:view"
                )
                .run();
        try {
            String port = context.getEnvironment().getProperty("local.server.port");
            assertThat(port).as("随机端口未就绪").isNotNull();
            body.run("http://127.0.0.1:" + port);
        } finally {
            context.close();
        }
    }

    /** 发一个 tools/call 请求。 */
    private static Result callTool(String baseUrl, String token, String tool, Map<String, Object> arguments)
            throws Exception {
        Map<String, Object> params = new LinkedHashMap<String, Object>();
        params.put("name", tool);
        params.put("arguments", arguments);
        Map<String, Object> payload = new LinkedHashMap<String, Object>();
        payload.put("jsonrpc", "2.0");
        payload.put("id", 1);
        payload.put("method", "tools/call");
        payload.put("params", params);

        byte[] bytes = JSON.writeValueAsBytes(payload);
        HttpURLConnection connection = (HttpURLConnection) new URL(baseUrl + "/mcp").openConnection();
        try {
            connection.setRequestMethod("POST");
            connection.setConnectTimeout(10000);
            connection.setReadTimeout(20000);
            connection.setDoOutput(true);
            connection.setRequestProperty("Content-Type", "application/json");
            if (token != null) {
                connection.setRequestProperty("Authorization", "Bearer " + token);
            }
            try (OutputStream out = connection.getOutputStream()) {
                out.write(bytes);
            }
            int status = connection.getResponseCode();
            InputStream stream = status >= 400 ? connection.getErrorStream() : connection.getInputStream();
            return new Result(status, readAll(stream));
        } finally {
            connection.disconnect();
        }
    }

    private static String readAll(InputStream stream) throws Exception {
        if (stream == null) {
            return "";
        }
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        byte[] chunk = new byte[4096];
        int read;
        while ((read = stream.read(chunk)) >= 0) {
            buffer.write(chunk, 0, read);
        }
        return new String(buffer.toByteArray(), StandardCharsets.UTF_8);
    }

    private static Map<String, Object> refreshArgs(String[] environments) {
        Map<String, Object> arguments = new LinkedHashMap<String, Object>();
        arguments.put("action", "refresh");
        if (environments != null) {
            arguments.put("environments", Arrays.asList(environments));
        }
        arguments.put("confirm", true);
        return arguments;
    }

    @Test
    void productionWriteIsRejectedOverRealHttp() throws Exception {
        withServer(baseUrl -> {
            Result result = callTool(baseUrl, WRITER, "infra_connections", refreshArgs(new String[]{"prod"}));
            JsonNode error = result.json().get("error");
            assertThat(error)
                    .as("生产写必须被拒绝；实际响应：%s", result.body)
                    .isNotNull();
            assertThat(error.toString())
                    .as("拒绝必须说明「生产」这个原因，而不是一句泛泛的失败")
                    .contains("生产");
        });
    }

    @Test
    void emptyEnvironmentsIsRejectedBecauseItMeansAllIncludingProduction() throws Exception {
        withServer(baseUrl -> {
            // 不传 environments = 全环境 = 含生产 → 必须拒绝（fail-closed）
            Result result = callTool(baseUrl, WRITER, "infra_connections", refreshArgs(null));
            assertThat(result.json().get("error"))
                    .as("留空 environments 等于全环境含生产，必须拒绝；实际：%s", result.body)
                    .isNotNull();
        });
    }

    @Test
    void nonProductionWriteIsNotBlockedByTheProductionBan() throws Exception {
        withServer(baseUrl -> {
            // 反向对照：qa 不是生产。护栏应放行到执行层（mock 可能返回别的错误），
            // 但**绝不能**是生产禁令的错误——否则上面的拒绝证明不了「精准」。
            Result result = callTool(baseUrl, WRITER, "infra_connections", refreshArgs(new String[]{"qa"}));
            if (result.body.contains("\"error\"")) {
                assertThat(result.body)
                        .as("qa 环境不应被生产禁令拦下；实际：%s", result.body)
                        .doesNotContain("生产写");
            }
        });
    }

    @Test
    void readOnlyKeyCannotWrite() throws Exception {
        withServer(baseUrl -> {
            Result result = callTool(baseUrl, READER, "infra_connections", refreshArgs(new String[]{"qa"}));
            assertThat(result.json().get("error"))
                    .as("只读 key 不能写；实际：%s", result.body)
                    .isNotNull();
        });
    }

    @Test
    void unknownEnvironmentLikeStagingIsAlsoRejectedOverRealHttp() throws Exception {
        // 2026-11-14：判定改成 fail-closed 白名单后，**不在测试白名单里的名字一律拦下**。
        // staging 是典型例子：它在旧的黑名单判据里完全不存在，因此旧实现会放它过去——
        // 而业务侧 EnvironmentDomains 认为它属生产域。这条端到端地证明缺口已闭合。
        withServer(baseUrl -> {
            Result result = callTool(baseUrl, WRITER, "infra_connections",
                    refreshArgs(new String[]{"staging"}));
            assertThat(result.json().get("error"))
                    .as("staging 不在测试白名单，必须按生产拦下；实际：%s", result.body)
                    .isNotNull();
        });
    }

    @Test
    void readOnlyKeyCanStillRead() throws Exception {
        withServer(baseUrl -> {
            Map<String, Object> arguments = new LinkedHashMap<String, Object>();
            arguments.put("action", "list");
            Result result = callTool(baseUrl, READER, "infra_connections", arguments);
            assertThat(result.status).isEqualTo(200);
            assertThat(result.json().get("error"))
                    .as("只读 key 的 list 不应被拒；实际：%s", result.body)
                    .isNull();
        });
    }
}
