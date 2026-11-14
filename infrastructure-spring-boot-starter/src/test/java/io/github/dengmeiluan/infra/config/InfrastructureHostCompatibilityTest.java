package io.github.dengmeiluan.infra.config;

import org.junit.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.Assert.assertTrue;

/**
 * **宿主兼容性守卫**：本 starter 会被装进别人的 Spring 容器，容器里通常还有别的 starter。
 *
 * <h3>为什么需要</h3>
 * 2026-11-16 把 2.0.99 装进真实宿主（quotehub，同时引入了另一个也提供 MCP 的 starter）后
 * 启动连续失败两次，两次都是「本 starter 占用了本该由宿主分配的名字/路径」：
 *
 * <ol>
 *   <li>bean 名撞车：{@code mcpAccessService} 已被另一个 starter 定义 →
 *       {@code A bean with that name has already been defined ... overriding is disabled}。
 *       注意 {@code @ConditionalOnMissingBean} 是**按类型**判的，不防重名。</li>
 *   <li>路由撞车：两个 starter 都写死 {@code GET /mcp} →
 *       {@code Ambiguous mapping ... There is already 'mcpController' bean method ... mapped}。</li>
 * </ol>
 *
 * <p>这两个缺陷在本仓 3456 个测试里全绿：单 starter 场景下都不冲突。
 * 所以必须有一条针对「会被一起引入」这个前提的守卫。
 *
 * <h3>本守卫钉什么</h3>
 * <ul>
 *   <li>所有 {@code @Bean} 的 bean 名必须以 {@code infrastructure} 开头
 *       （路由路径已由 {@code infrastructure.mcp.path} 可配置，见 MCP.md）。</li>
 *   <li>解析不出 bean 名也算失败——守卫不允许「看不懂就放过」。</li>
 *   <li>不把注释里的 {@code @Bean} 字样、以及 {@code @Bean(destroyMethod = "...")}
 *       这类**非命名属性**当成 bean 名（第一版就误报了 6 处）。</li>
 * </ul>
 */
public class InfrastructureHostCompatibilityTest {

    private static final String SRC = "src/main/java";

    @Test
    public void allBeanNamesMustBeNamespaced() throws IOException {
        List<String> offenders = new ArrayList<String>();
        for (Path file : javaSources()) {
            List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
            for (int i = 0; i < lines.size(); i++) {
                if (!isRealBeanAnnotation(lines.get(i))) {
                    continue;
                }
                String beanName = resolveBeanName(lines, i);
                if (beanName == null) {
                    offenders.add(file.getFileName() + ":" + (i + 1) + " 无法解析 bean 名");
                } else if (!beanName.startsWith("infrastructure")) {
                    offenders.add(file.getFileName() + ":" + (i + 1) + " bean 名 `" + beanName + "`");
                }
            }
        }
        assertTrue(
                "下列 @Bean 的 bean 名没有 infrastructure 前缀——宿主里若已有同名 bean 会启动失败"
                        + "（@ConditionalOnMissingBean 按类型判，不防重名）：\n  "
                        + String.join("\n  ", offenders),
                offenders.isEmpty());
    }

    @Test
    public void guardIsNotVacuous() throws IOException {
        int beanCount = 0;
        for (Path file : javaSources()) {
            for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                if (isRealBeanAnnotation(line)) {
                    beanCount += 1;
                }
            }
        }
        assertTrue("只扫到 " + beanCount + " 个 @Bean，扫描路径或解析可能失效", beanCount >= 30);
    }

    /** 该行是否是真正的 @Bean 注解（排除注释里的字样）。 */
    private static boolean isRealBeanAnnotation(String line) {
        String t = line.trim();
        if (t.startsWith("//") || t.startsWith("*") || t.startsWith("/*") || t.startsWith("#")) {
            return false;
        }
        return t.contains("@Bean") && !t.contains("</");
    }

    /**
     * 解析 bean 名：{@code @Bean("x")} / {@code @Bean(name = "x")} 优先；
     * 其它形态（如 {@code @Bean(destroyMethod = "shutdown")}）一律回落到方法名。
     */
    private static String resolveBeanName(List<String> lines, int beanLine) {
        String line = lines.get(beanLine);
        int at = line.indexOf("@Bean");
        String rest = line.substring(at + "@Bean".length()).trim();
        if (rest.startsWith("(")) {
            int close = rest.indexOf(')');
            if (close > 0) {
                String args = rest.substring(1, close).trim();
                if (args.startsWith("\"")) {
                    int q = args.indexOf('"', 1);
                    if (q > 1) {
                        return args.substring(1, q);
                    }
                } else if (args.startsWith("name")) {
                    int q1 = args.indexOf('"');
                    int q2 = q1 > 0 ? args.indexOf('"', q1 + 1) : -1;
                    if (q1 > 0 && q2 > q1) {
                        return args.substring(q1 + 1, q2);
                    }
                }
            }
        }
        // 回落到方法名
        for (int j = beanLine + 1; j < lines.size() && j < beanLine + 12; j++) {
            String candidate = lines.get(j).trim();
            if (candidate.isEmpty() || candidate.startsWith("@")) {
                continue;
            }
            int paren = candidate.indexOf('(');
            if (paren <= 0) {
                continue;
            }
            String[] tokens = candidate.substring(0, paren).trim().split("\\s+");
            String method = tokens[tokens.length - 1];
            return method.matches("\\w+") ? method : null;
        }
        return null;
    }

    private static List<Path> javaSources() throws IOException {
        try (Stream<Path> walk = Files.walk(Paths.get(SRC))) {
            return walk.filter(p -> p.toString().endsWith(".java")).collect(Collectors.toList());
        }
    }
}
