package io.github.dengmeiluan.infra.config;

import org.junit.platform.suite.api.SelectClasses;
import org.junit.platform.suite.api.Suite;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.audit.RequestAttributeInfrastructureAuditEnrichment;
import io.github.dengmeiluan.infra.spi.InfrastructureAuditEnrichment;
import io.github.dengmeiluan.infra.spi.InfrastructureSecurityContext;
import io.github.dengmeiluan.infra.spi.NoOpInfrastructureAuditEnrichment;
import org.apache.ibatis.session.SqlSessionFactory;
import org.junit.Test;
import org.mybatis.spring.boot.autoconfigure.MybatisAutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.transaction.support.TransactionTemplate;
import javax.sql.DataSource;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * HostCompatibilityTests 域套件容器：成员为原有测试类，原样收录为静态嵌套类。
 * 容器经 @SelectClasses 显式选中嵌套成员，由 platform suite 引擎逐类执行；
 * 每个嵌套类由 surefire 按 *Test.class 模式独立发现、独立生命周期——
 * jupiter 与 vintage 各按自身注解执行，互不干扰。
 * @see InfrastructureAutoConfigurationOrderingTest
 * @see InfrastructureHostCompatibilityTest
 */
@Suite
@SelectClasses({HostCompatibilityTests.InfrastructureAutoConfigurationOrderingTest.class, HostCompatibilityTests.InfrastructureHostCompatibilityTest.class})
public final class HostCompatibilityTests {
    private HostCompatibilityTests() {
    }

    // ──── InfrastructureAutoConfigurationOrderingTest ────

    /**
     * 自动配置排序回归锁（F1）：starter 注册了 SqlSessionFactory 类型 Bean，
     * 必须先声明排在宿主 MybatisAutoConfiguration 之后处理，否则其
     * sqlSessionFactory 的 @ConditionalOnMissingBean 判定被 starter 抢跑，
     * 宿主 mapper 按类型注入时被静默接管。
     */
    public static class InfrastructureAutoConfigurationOrderingTest {

        // 本类关注点为自动配置排序而非迁移：显式关闭 starter Flyway，避免默认
        // locations（classpath:infra-schema）下 MySQL 方言业务脚本在 H2 上执行。
        private final ApplicationContextRunner runner = new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(
                        MybatisAutoConfiguration.class, InfrastructureAutoConfiguration.class))
                .withPropertyValues("infrastructure.flyway.enabled=false")
                .withBean(InfrastructureSecurityContext.class,
                        GuardChainTests.InfrastructureSpiGuardTest::stubSecurityContext)
                // Task 3 组件全图含 ObjectMapper 注入点（catalog/export/ws 等）；
                // 生产宿主由 JacksonAutoConfiguration 提供，runner 切片显式补位。
                .withBean(ObjectMapper.class, ObjectMapper::new)
                // SnapshotStoreImpl 需要容器 TransactionTemplate；生产宿主由 DataSourceTransactionManager
                // 体系提供，runner 切片以 mock 补位（本类不断言事务行为，仅要求装配图完整）。
                .withBean(TransactionTemplate.class,
                        () -> org.mockito.Mockito.mock(TransactionTemplate.class))
                .withBean(DataSource.class, () -> GuardChainTests.InfrastructureSpiGuardTest.h2("infra_ordering_host"),
                        // 双数据源下宿主 MyBatis 的 @ConditionalOnSingleCandidate 需要 primary 裁定
                        beanDefinition -> beanDefinition.setPrimary(true))
                // 1.0.17：infra 侧独立数据源（按名注册；宿主 MyBatis 按类型只见宿主数据源）
                .withBean("infrastructureDataSource", DataSource.class, () -> GuardChainTests.InfrastructureSpiGuardTest.h2("infra_ordering"));

        @Test
        public void hostSqlSessionFactoryNotSuppressedByStarter() {
            runner.run(context -> {
                assertNull("上下文不应启动失败：" + context.getStartupFailure(),
                        context.getStartupFailure());
                Object host = context.getBean("sqlSessionFactory");
                assertNotNull("宿主 sqlSessionFactory 应存在（MybatisAutoConfiguration 未 back off）", host);
                Object infra = context.getBean("infrastructureSqlSessionFactory");
                assertNotNull("infrastructureSqlSessionFactory 应存在", infra);
                assertTrue("宿主 sqlSessionFactory 类型应为 SqlSessionFactory，实际：" + host.getClass(),
                        host instanceof SqlSessionFactory);
                assertTrue("infrastructureSqlSessionFactory 类型应为 SqlSessionFactory，实际：" + infra.getClass(),
                        infra instanceof SqlSessionFactory);
                assertNotSame("两个 SqlSessionFactory 不得为同一实例", host, infra);
            });
        }

        @Test
        public void defaultAuditEnrichmentRegisteredWhenHostAbsent() {
            runner.run(context -> {
                assertNull("上下文不应启动失败：" + context.getStartupFailure(),
                        context.getStartupFailure());
                InfrastructureAuditEnrichment bean = context.getBean(InfrastructureAuditEnrichment.class);
                assertNotNull("宿主未装配时应注册默认 InfrastructureAuditEnrichment", bean);
                assertTrue("默认实现应为 RequestAttributeInfrastructureAuditEnrichment，实际：" + bean.getClass(),
                        bean instanceof RequestAttributeInfrastructureAuditEnrichment);
            });
        }
    }


    // ──── InfrastructureHostCompatibilityTest ────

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
    public static class InfrastructureHostCompatibilityTest {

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

}
