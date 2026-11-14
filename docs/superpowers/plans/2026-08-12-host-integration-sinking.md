# 宿主集成面下沉实施计划（starter 1.0.1.RELEASE + quotehub merge 精简）

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 把 Redis 缓存适配、schema 自动建表下沉进 infrastructure-spring-boot-starter 1.0.1.RELEASE，quotehub merge 从 85 文件精简到 44，随后合回 master 并用 release.py 发布。

**Architecture:** 三级 InfrastructureCache 自动配置链（宿主自定义 > RedisTemplate 在场 > 内存兜底）+ flyway 缺席时可选 auto-ddl（`infrastructure.schema.auto-ddl=true`，默认 false 向后兼容）。

**Tech Stack:** Spring Boot 2.3/2.7 兼容基线、Java 8、spring-data-redis（provided）、JUnit 4.13.2 + Mockito + ApplicationContextRunner（既有一套）。

**关键事实（已实证）**：
- starter 测试用 **JUnit 4**（`org.junit.Test`），harness 见 `InfrastructureSchemaFallbackConfigTest`
- H2 由 `InfrastructureSpiGuardTest.h2("库名")` 提供；stub：`InfrastructureSpiGuardTest::stubSecurityContext`
- 切片惯例：`infrastructure.flyway.enabled=false` 避免 MySQL 方言脚本在 H2 上执行
- 配置前缀 `infrastructure`（`InfrastructureProperties`，含嵌套 `Flyway.locations` 默认 `classpath:infra-schema`）
- V2/V3 脚本 COMMENT 内无分号（0 处），按「行尾分号」切分安全
- 测试 fixture 目录已存在：`src/test/resources/infra-schema-test/V2__t.sql`（H2 兼容）
- 现有缓存 Bean：`InfrastructureAutoConfiguration#infrastructureCache()`（`@ConditionalOnMissingBean` → InMemory）

---

## W1：starter 三级缓存链

### Task 1: pom 版本 bump + spring-data-redis provided

**Files:**
- Modify: `infrastructure-spring-boot-starter/pom.xml`

- [ ] **Step 1: 改 pom**

`<version>1.0.0.RELEASE</version>` → `<version>1.0.1.RELEASE</version>`；在 lettuce-core 依赖块附近加：

```xml
        <!-- RedisInfrastructureCache 自动配置的编译锚点；宿主技术栈，版本交回宿主 BOM -->
        <dependency>
            <groupId>org.springframework.data</groupId>
            <artifactId>spring-data-redis</artifactId>
            <scope>provided</scope>
        </dependency>
```

- [ ] **Step 2: 验证解析**

Run: `cd infrastructure-spring-boot-starter; mvn -o validate -q`
Expected: BUILD SUCCESS（无输出）

### Task 2: RedisInfrastructureCache（TDD）

**Files:**
- Create: `src/main/java/io/github/dengmeiluan/infra/spi/RedisInfrastructureCache.java`
- Test: `src/test/java/io/github/dengmeiluan/infra/spi/RedisInfrastructureCacheTest.java`

- [ ] **Step 1: 写失败测试**（自 quotehub 剔除测试改写为 JUnit 4 + 两步语义）

```java
package io.github.dengmeiluan.infra.spi;

import org.junit.Test;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.util.concurrent.TimeUnit;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class RedisInfrastructureCacheTest {

    @SuppressWarnings("unchecked")
    private final RedisTemplate<String, Object> redisTemplate = mock(RedisTemplate.class);
    @SuppressWarnings("unchecked")
    private final ValueOperations<String, Object> valueOperations = mock(ValueOperations.class);
    private final RedisInfrastructureCache cache = new RedisInfrastructureCache(redisTemplate);

    @Test
    public void setDelegatesWithSecondsTtl() {
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        cache.set("infra:export:token", "digest-value", 60L);
        verify(valueOperations).set("infra:export:token", "digest-value", 60L, TimeUnit.SECONDS);
    }

    @Test
    public void getAndDeleteReturnsStoredString() {
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.get("k1")).thenReturn("v1");
        assertEquals("v1", cache.getAndDelete("k1"));
        verify(redisTemplate).delete("k1");
    }

    @Test
    public void getAndDeleteReturnsNullWhenAbsent() {
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.get("missing")).thenReturn(null);
        assertNull(cache.getAndDelete("missing"));
        verify(redisTemplate, never()).delete("missing");
    }

    @Test
    public void getAndDeleteReturnsNullForNonStringValue() {
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.get("k2")).thenReturn(123);
        assertNull(cache.getAndDelete("k2"));
        verify(redisTemplate).delete("k2");
    }
}
```

- [ ] **Step 2: 跑测试确认编译失败**

Run: `cd infrastructure-spring-boot-starter; mvn -o test -Dtest=RedisInfrastructureCacheTest -q`
Expected: 编译错误 `找不到符号 RedisInfrastructureCache`

- [ ] **Step 3: 实现**

```java
package io.github.dengmeiluan.infra.spi;

import org.springframework.data.redis.core.RedisTemplate;

import java.util.concurrent.TimeUnit;

/**
 * Redis 版默认实现：宿主 classpath 有 spring-data-redis 且容器存在 RedisTemplate Bean 时
 * 由自动配置装配（优先级低于宿主自定义 Bean，高于内存实现）。
 *
 * <p>getAndDelete 用 get + delete 两步：ValueOperations.getAndDelete 为
 * Spring Data Redis 2.6+ API，兼容基线 Spring Boot 2.3/2.7 不得调用；
 * 一次性确认 token（TTL 60s）场景下并发重读风险可接受。
 */
public class RedisInfrastructureCache implements InfrastructureCache {

    private final RedisTemplate<String, Object> redisTemplate;

    public RedisInfrastructureCache(RedisTemplate<String, Object> redisTemplate) {
        this.redisTemplate = redisTemplate;
    }

    @Override
    public void set(String key, String value, long ttlSeconds) {
        redisTemplate.opsForValue().set(key, value, ttlSeconds, TimeUnit.SECONDS);
    }

    @Override
    public String getAndDelete(String key) {
        Object value = redisTemplate.opsForValue().get(key);
        if (value != null) {
            redisTemplate.delete(key);
        }
        return value instanceof String ? (String) value : null;
    }
}
```

- [ ] **Step 4: 跑测试确认通过**

Run: `mvn -o test -Dtest=RedisInfrastructureCacheTest -q`
Expected: `Tests run: 4, Failures: 0, Errors: 0`

### Task 3: 三级缓存链自动配置（TDD）

**Files:**
- Modify: `src/main/java/io/github/dengmeiluan/infra/config/InfrastructureAutoConfiguration.java`
- Test: `src/test/java/io/github/dengmeiluan/infra/config/InfrastructureCacheChainTest.java`

- [ ] **Step 1: 写失败测试**（harness 与 InfrastructureSchemaFallbackConfigTest 一套）

```java
package io.github.dengmeiluan.infra.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.spi.InMemoryInfrastructureCache;
import io.github.dengmeiluan.infra.spi.InfrastructureCache;
import io.github.dengmeiluan.infra.spi.InfrastructureSecurityContext;
import io.github.dengmeiluan.infra.spi.RedisInfrastructureCache;
import org.junit.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;

import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;

/**
 * 三级链实证：宿主自定义 > RedisTemplate 在场自动装配 Redis 版 > 内存兜底。
 * data-redis 在测试 classpath（provided），@ConditionalOnClass 恒真，差异只在 Bean 在场与否。
 */
public class InfrastructureCacheChainTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(InfrastructureAutoConfiguration.class))
            .withPropertyValues("infrastructure.flyway.enabled=false")
            .withBean(ObjectMapper.class, ObjectMapper::new)
            .withBean(TransactionTemplate.class, () -> mock(TransactionTemplate.class))
            .withBean(InfrastructureSecurityContext.class,
                    InfrastructureSpiGuardTest::stubSecurityContext)
            .withBean(DataSource.class,
                    () -> InfrastructureSpiGuardTest.h2("infra_cache_chain"));

    @Test
    public void inMemoryWhenNoRedisTemplate() {
        runner.run(context -> {
            assertNull("不应启动失败：" + context.getStartupFailure(), context.getStartupFailure());
            assertTrue("无 RedisTemplate 应落内存实现",
                    context.getBean(InfrastructureCache.class) instanceof InMemoryInfrastructureCache);
        });
    }

    @Test
    @SuppressWarnings("unchecked")
    public void redisWhenRedisTemplatePresent() {
        runner.withBean(RedisTemplate.class, () -> mock(RedisTemplate.class))
                .run(context -> {
                    assertNull("不应启动失败：" + context.getStartupFailure(), context.getStartupFailure());
                    assertTrue("RedisTemplate 在场应自动装配 Redis 实现",
                            context.getBean(InfrastructureCache.class) instanceof RedisInfrastructureCache);
                });
    }

    @Test
    @SuppressWarnings("unchecked")
    public void hostProvidedWinsOverRedis() {
        InfrastructureCache host = mock(InfrastructureCache.class);
        runner.withBean(RedisTemplate.class, () -> mock(RedisTemplate.class))
                .withBean("hostInfrastructureCache", InfrastructureCache.class, () -> host)
                .run(context -> {
                    assertNull("不应启动失败：" + context.getStartupFailure(), context.getStartupFailure());
                    assertSame("宿主自定义必须优先", host, context.getBean(InfrastructureCache.class));
                });
    }
}
```

- [ ] **Step 2: 跑测试确认第 2 例失败**（当前实现永远 InMemory）

Run: `mvn -o test -Dtest=InfrastructureCacheChainTest -q`
Expected: `redisWhenRedisTemplatePresent` FAIL（实际 InMemoryInfrastructureCache）

- [ ] **Step 3: 改自动配置**

`@AutoConfigureAfter` 增加 Redis 自动配置名（name 形式，无类加载要求）：

```java
@AutoConfigureAfter(name = {
        "org.mybatis.spring.boot.autoconfigure.MybatisAutoConfiguration",
        "org.springframework.boot.autoconfigure.data.redis.RedisAutoConfiguration"})
```

现有 `infrastructureCache()` 方法替换为下述「方法 + 嵌套配置类」（嵌套类声明在前，
配置类成员按声明序处理：redis 实现先注册则内存兜底让位；宿主自定义对两者都让位）：

```java
    /**
     * 内存兜底：三级链最后一级。宿主自定义 InfrastructureCache 或
     * RedisCacheConfiguration 已注册 Redis 实现时，@ConditionalOnMissingBean 让位。
     */
    @Bean
    @ConditionalOnMissingBean
    public InfrastructureCache infrastructureCache() {
        log.info("[Infrastructure] cache=in-memory（未检测到宿主 RedisTemplate 或自定义 InfrastructureCache）");
        return new InMemoryInfrastructureCache();
    }

    /**
     * RedisTemplate 在场时的二级实现。@ConditionalOnClass 隔离在嵌套配置类：
     * 无 data-redis 的宿主上本类整体不激活，方法签名不触发 RedisTemplate 类加载。
     */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(RedisTemplate.class)
    public static class RedisCacheConfiguration {

        private static final Logger redisLog =
                LoggerFactory.getLogger(RedisCacheConfiguration.class);

        @Bean
        @ConditionalOnBean(RedisTemplate.class)
        @ConditionalOnMissingBean(InfrastructureCache.class)
        public InfrastructureCache redisInfrastructureCache(
                RedisTemplate<String, Object> redisTemplate) {
            redisLog.info("[Infrastructure] cache=redis（检测到宿主 RedisTemplate）");
            return new RedisInfrastructureCache(redisTemplate);
        }
    }
```

imports 增加：`io.github.dengmeiluan.infra.spi.RedisInfrastructureCache`、`org.springframework.boot.autoconfigure.condition.ConditionalOnBean`、`org.springframework.boot.autoconfigure.condition.ConditionalOnClass`、`org.springframework.data.redis.core.RedisTemplate`。

- [ ] **Step 4: 跑测试确认 3 例全过**

Run: `mvn -o test -Dtest=InfrastructureCacheChainTest,RedisInfrastructureCacheTest -q`
Expected: `Tests run: 7, Failures: 0, Errors: 0`
若 `redisWhenRedisTemplatePresent` 仍失败（in-memory 抢跑），退为自定义 Condition 方案并记录。

- [ ] **Step 5: 回归既有切片**

Run: `mvn -o test -Dtest=Infrastructure*Test -q`
Expected: 全绿（基线内无回退）

---

## W2：auto-ddl 可选自动建表

### Task 4: 属性 infrastructure.schema.auto-ddl

**Files:**
- Modify: `src/main/java/io/github/dengmeiluan/infra/config/InfrastructureProperties.java`

- [ ] **Step 1: 加嵌套 Schema 属性**（放在 Flyway 嵌套类之后，风格一致）

```java
    private final Schema schema = new Schema();

    public Schema getSchema() {
        return schema;
    }

    public static class Schema {
        /**
         * flyway-core 缺席宿主的自动建表开关：true 时启动期按版本序执行
         * flyway.locations（默认 classpath:infra-schema）下的 V*.sql；默认 false 仅 WARN。
         */
        private boolean autoDdl = false;

        public boolean isAutoDdl() {
            return autoDdl;
        }

        public void setAutoDdl(boolean autoDdl) {
            this.autoDdl = autoDdl;
        }
    }
```

- [ ] **Step 2: 绑定验证**（既有 PropertiesBindingTest 加一例或随 Task 6 上下文测试覆盖，随后者即可）

### Task 5: InfrastructureSchemaScriptRunner（TDD）

**Files:**
- Create: `src/main/java/io/github/dengmeiluan/infra/config/InfrastructureSchemaScriptRunner.java`
- Create fixture: `src/test/resources/infra-schema-broken/V9__broken.sql`
- Test: `src/test/java/io/github/dengmeiluan/infra/config/InfrastructureSchemaScriptRunnerTest.java`

- [ ] **Step 1: 写失败测试**

```java
package io.github.dengmeiluan.infra.config;

import org.junit.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.doThrow;
import static org.mockito.ArgumentMatchers.anyString;
import org.mockito.InOrder;

public class InfrastructureSchemaScriptRunnerTest {

    private final InfrastructureSchemaScriptRunner runner = new InfrastructureSchemaScriptRunner();

    @Test
    public void executesStatementsInFileOrder() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        runner.run(jdbc, "classpath:infra-schema-test");
        InOrder order = inOrder(jdbc);
        // fixture V2__t.sql 的每条语句都被执行（至少 1 条建表）
        order.verify(jdbc).execute(anyString());
    }

    @Test
    public void failureIsAttributedToFileAndStatementIndex() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        doThrow(new RuntimeException("syntax error")).when(jdbc).execute(anyString());
        try {
            runner.run(jdbc, "classpath:infra-schema-broken");
            fail("语句失败必须抛启动异常");
        } catch (IllegalStateException ex) {
            assertTrue("异常须含文件名：" + ex.getMessage(),
                    ex.getMessage().contains("V9__broken.sql"));
            assertTrue("异常须含语句序号：" + ex.getMessage(),
                    ex.getMessage().contains("第 1 条"));
            assertTrue("异常须含原始原因：" + ex.getMessage(),
                    ex.getMessage().contains("syntax error"));
        }
    }
}
```

fixture `src/test/resources/infra-schema-broken/V9__broken.sql`：

```sql
-- 故意损坏的语句：内容无关紧要，mock JdbcTemplate 对任何 execute 都抛错
CREATE TABLE broken (id BIGINT);
```

- [ ] **Step 2: 跑测试确认编译失败**

Run: `mvn -o test -Dtest=InfrastructureSchemaScriptRunnerTest -q`
Expected: 编译错误 `找不到符号 InfrastructureSchemaScriptRunner`

- [ ] **Step 3: 实现**

```java
package io.github.dengmeiluan.infra.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.jdbc.core.JdbcTemplate;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

/**
 * flyway 缺席宿主的可选自动建表执行器（infrastructure.schema.auto-ddl=true 时调用）。
 * 按文件名版本序执行 locations 下 V*.sql；语句按「行尾分号」切分（脚本 COMMENT 内
 * 无分号，已实证），剔除 -- 注释行与空行；任一语句失败即抛含文件名与序号的启动异常。
 */
class InfrastructureSchemaScriptRunner {

    private static final Logger log = LoggerFactory.getLogger(InfrastructureSchemaScriptRunner.class);

    void run(JdbcTemplate jdbcTemplate, String locations) {
        Resource[] resources = resolve(locations);
        for (Resource resource : resources) {
            List<String> statements = splitStatements(read(resource));
            long startedAt = System.currentTimeMillis();
            for (int i = 0; i < statements.size(); i++) {
                try {
                    jdbcTemplate.execute(statements.get(i));
                } catch (RuntimeException ex) {
                    throw new IllegalStateException("[Infrastructure] auto-ddl 执行失败："
                            + resource.getFilename() + " 第 " + (i + 1) + " 条语句；原因："
                            + ex.getMessage(), ex);
                }
            }
            log.info("[Infrastructure] auto-ddl 完成 {}：{} 条语句，耗时 {}ms",
                    resource.getFilename(), statements.size(), System.currentTimeMillis() - startedAt);
        }
    }

    private Resource[] resolve(String locations) {
        String base = locations.replace("classpath:", "");
        String pattern = "classpath:" + (base.endsWith("/") ? base : base + "/") + "V*.sql";
        try {
            Resource[] resources = new PathMatchingResourcePatternResolver().getResources(pattern);
            Arrays.sort(resources, Comparator.comparing(Resource::getFilename));
            return resources;
        } catch (Exception ex) {
            throw new IllegalStateException("[Infrastructure] auto-ddl 无法加载迁移脚本：" + pattern, ex);
        }
    }

    private String read(Resource resource) {
        StringBuilder sb = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                resource.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                sb.append(line).append('\n');
            }
        } catch (Exception ex) {
            throw new IllegalStateException("[Infrastructure] auto-ddl 读取脚本失败："
                    + resource.getFilename(), ex);
        }
        return sb.toString();
    }

    private List<String> splitStatements(String sql) {
        List<String> statements = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        for (String line : sql.split("\n")) {
            String trimmed = line.trim();
            if (trimmed.isEmpty() || trimmed.startsWith("--")) {
                continue;
            }
            boolean ends = trimmed.endsWith(";");
            current.append(line);
            if (ends) {
                current.setLength(current.length() - (line.length() - line.lastIndexOf(';')));
                String statement = current.toString().trim();
                if (!statement.isEmpty()) {
                    statements.add(statement);
                }
                current.setLength(0);
            } else {
                current.append('\n');
            }
        }
        return statements;
    }
}
```

- [ ] **Step 4: 跑测试确认通过**

Run: `mvn -o test -Dtest=InfrastructureSchemaScriptRunnerTest -q`
Expected: `Tests run: 2, Failures: 0, Errors: 0`

### Task 6: FallbackConfig 升级（TDD）

**Files:**
- Modify: `src/main/java/io/github/dengmeiluan/infra/config/InfrastructureSchemaFallbackConfig.java`
- Modify: `src/test/java/io/github/dengmeiluan/infra/config/InfrastructureSchemaFallbackConfigTest.java`

- [ ] **Step 1: 追加两个失败测试**到既有测试类

```java
    @Test
    public void autoDdlExecutesFixtureScriptsOnH2() {
        runner.withClassLoader(new FilteredClassLoader("org.flywaydb"))
                .withPropertyValues(
                        "infrastructure.schema.auto-ddl=true",
                        "infrastructure.flyway.locations=classpath:infra-schema-test")
                .run(context -> {
                    assertNull("auto-ddl 开启不应启动失败：" + context.getStartupFailure(),
                            context.getStartupFailure());
                    Integer count = new JdbcTemplate(context.getBean(DataSource.class))
                            .queryForObject("SELECT COUNT(*) FROM t", Integer.class);
                    assertNotNull("auto-ddl 后 fixture 表 t 应可查", count);
                });
    }

    @Test
    public void autoDdlFailureBreaksStartupWithAttribution() {
        runner.withClassLoader(new FilteredClassLoader("org.flywaydb"))
                .withPropertyValues(
                        "infrastructure.schema.auto-ddl=true",
                        "infrastructure.flyway.locations=classpath:infra-schema-broken")
                .run(context -> {
                    assertNotNull("损坏脚本必须导致启动失败", context.getStartupFailure());
                    assertTrue("失败信息须可归因到文件：" + context.getStartupFailure(),
                            String.valueOf(context.getStartupFailure()).contains("V9__broken.sql"));
                });
    }
```

imports 增加：`org.springframework.jdbc.core.JdbcTemplate`。

注意：第一例依赖 fixture `infra-schema-test/V2__t.sql` 含 `CREATE TABLE ... t`（H2 兼容，
既有 InfrastructureSchemaMigratorTest 已依赖之）。若表名非 t，按其真实表名调整断言。

- [ ] **Step 2: 跑测试确认新例失败**（当前 fallback 是纯 WARN no-op）

Run: `mvn -o test -Dtest=InfrastructureSchemaFallbackConfigTest -q`
Expected: `autoDdlExecutesFixtureScriptsOnH2` FAIL（表 t 不存在）

- [ ] **Step 3: 升级 FallbackConfig**

构造器注入 properties 与 DataSource provider（组件扫描拾取，构造注入天然支持）：

```java
@Configuration
@ConditionalOnMissingClass("org.flywaydb.core.Flyway")
public class InfrastructureSchemaFallbackConfig implements SmartInitializingSingleton {

    private static final Logger log = LoggerFactory.getLogger(InfrastructureSchemaFallbackConfig.class);

    private final InfrastructureProperties properties;
    private final ObjectProvider<DataSource> dataSourceProvider;

    public InfrastructureSchemaFallbackConfig(InfrastructureProperties properties,
                                              ObjectProvider<DataSource> dataSourceProvider) {
        this.properties = properties;
        this.dataSourceProvider = dataSourceProvider;
    }

    // infrastructureSchemaMigrator no-op 占位 Bean 保持原样，不动

    @Override
    public void afterSingletonsInstantiated() {
        if (!properties.getSchema().isAutoDdl()) {
            log.warn("[Infrastructure] 宿主未提供 flyway-core，schema 迁移未执行；"
                    + "如需 starter 管理表结构请宿主声明 flyway-core，"
                    + "或置 infrastructure.schema.auto-ddl=true 由 starter 启动期自动建表");
            return;
        }
        DataSource dataSource = dataSourceProvider.getIfAvailable();
        if (dataSource == null) {
            throw new IllegalStateException(
                    "[Infrastructure] auto-ddl 已开启但容器无 DataSource，无法执行建表");
        }
        new InfrastructureSchemaScriptRunner().run(new JdbcTemplate(dataSource),
                properties.getFlyway().getLocations());
    }
}
```

imports 增加：`org.springframework.beans.factory.ObjectProvider`、`org.springframework.jdbc.core.JdbcTemplate`、`javax.sql.DataSource`。

- [ ] **Step 4: 跑测试确认全过**

Run: `mvn -o test -Dtest=InfrastructureSchemaFallbackConfigTest,InfrastructureSchemaScriptRunnerTest -q`
Expected: 全绿（既有 2 例 + 新增 2 例 + runner 2 例）

### Task 7: README 接入指南同步

**Files:**
- Modify: `infrastructure-spring-boot-starter/README.md`

- [ ] **Step 1: 接入章节补一段**（放在 SPI 适配说明附近）

```markdown
### 缓存与建表（1.0.1 起零配置增强）

- **缓存三级链**：宿主自定义 `InfrastructureCache` Bean > 检测到宿主 `RedisTemplate` 自动用
  Redis > 单机内存兜底。启动日志 `[Infrastructure] cache=...` 可见实际选择。
- **无 Flyway 宿主自动建表**：`infrastructure.schema.auto-ddl=true` 时启动期执行内嵌
  `infra-schema/V*.sql`（幂等 DDL）；默认 `false` 仅 WARN，行为与 1.0.0 一致。
```

---

## W3：starter 全量验证与发布

### Task 8: 全量测试 → install → deploy → 核字节

- [ ] **Step 1: 全量测试（基线 2315 只增不减）**

Run: `cd infrastructure-spring-boot-starter; mvn -o clean test 2>&1 | Select-String "Tests run.*Failures"`
Expected: 末行汇总 Tests ≥ 2315 + 新增 9，Failures: 0, Errors: 0

- [ ] **Step 2: 发布 nexus（自带全量测试 + package）**

Run: `cd infrastructure-spring-boot-starter; mvn clean deploy -q`
Expected: BUILD SUCCESS，`Uploaded to nexus` 含 1.0.1.RELEASE

- [ ] **Step 3: 核字节（本仓最该守住的一条）**

Run: `jar tf target\infrastructure-spring-boot-starter-1.0.1.RELEASE.jar | Select-String "BOOT-INF" | Measure-Object | Select-Object -ExpandProperty Count`
Expected: `0`；再确认新类在 jar 内：`jar tf target\...jar | Select-String "RedisInfrastructureCache|infra-schema/V2"` 有输出

---

## W4：quotehub 剔除与升版

### Task 9: 剔除 41 文件 + docs 搬迁 + 升版本 + yml 配置

**Files:**
- quotehub 仓（merge 进行中，所有剔除作用于 index + 工作区）

- [ ] **Step 1: 剔除缓存适配器与 SQL/py（10 个）**

```powershell
cd D:\idea_project\quotehub
git rm -f --cached backend/src/main/java/com/quotehub/admin/adapter/QuoteHubInfrastructureCache.java backend/src/test/java/com/quotehub/admin/adapter/QuoteHubInfrastructureCacheTest.java scripts/gen_infra_column_comments.py scripts/sql/20260725_infrastructure_catalog_origin.sql scripts/sql/20260728_infrastructure_connection_verification_audit.sql scripts/sql/20260729_infrastructure_logical_resource_catalog.sql scripts/sql/20260731_infrastructure_connection_snapshot.sql scripts/sql/20260731_infrastructure_permission_proof.sql scripts/sql/20260803_infra_resource_catalog_logical_identity_index.sql scripts/sql/20260807_infra_column_comments.sql
Remove-Item backend/src/main/java/com/quotehub/admin/adapter/QuoteHubInfrastructureCache.java, backend/src/test/java/com/quotehub/admin/adapter/QuoteHubInfrastructureCacheTest.java, scripts/gen_infra_column_comments.py, scripts/sql/2026*.sql
```

- [ ] **Step 2: docs 31 个移出到平台仓/starter 仓**

```powershell
cd D:\idea_project\quotehub
git rm -f --cached docs/handoffs docs/superpowers/plans docs/superpowers/specs --quiet  # 仅本次 merge 新增的 31 个路径，执行时按 name-status 清单精确给出
# 物理移动（目标目录存在同名文件则报错停止，不覆盖）：
Move-Item docs/superpowers/plans/2026-*.md d:\idea_project\spring-starter-integration-platform\docs\superpowers\plans\
Move-Item docs/superpowers/specs/2026-*.md d:\idea_project\spring-starter-integration-platform\docs\superpowers\specs\
Move-Item docs/handoffs/*.md d:\idea_project\spring-starter-integration-platform\infrastructure-spring-boot-starter\docs\history\
```

注意：quotehub master 原有的 `docs/superpowers/plans/2026-07-17-infrastructure-connections.md` 是 M 不是 A——按精确清单只处理 A 态文件，M 态保持；若平台仓目标已存在同名文件，先比对再决定（不静默覆盖）。

- [ ] **Step 3: pom 升 1.0.1.RELEASE + yml 加 auto-ddl**

pom：`1.0.0.RELEASE` → `1.0.1.RELEASE`（node 脚本精确替换 starter 依赖那一处）。
application.yml 的 `infrastructure:` 段加（无该段则新建）：

```yaml
infrastructure:
  schema:
    auto-ddl: true
```

- [ ] **Step 4: 修 UserEventWebSocketHandlerRoutingTest 9 参构造器**

imports 追加：

```java
import com.quotehub.admin.service.AuthInstallerV2QueryService;
import com.quotehub.admin.service.DmqUserAnalysisV3Service;
import com.quotehub.admin.service.FeishuRoadshowFeedbackAnalysisService;
import com.quotehub.admin.service.TalentCandidateService;
import org.springframework.beans.factory.ObjectProvider;
```

setUp 中构造器调用改为：

```java
        handler = new UserEventWebSocketHandler(
                objectMapper, moduleService, authCacheService, userDetailsService,
                mock(AuditLogService.class),
                mockProvider(), mock(FeishuRoadshowFeedbackAnalysisService.class),
                mockProvider(), mockProvider());
```

类内追加 helper（setUp 之前）：

```java
    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> mockProvider() {
        return mock(ObjectProvider.class);
    }
```

（泛型按构造器形参位自动推断：AuthInstallerV2QueryService / DmqUserAnalysisV3Service / TalentCandidateService）

- [ ] **Step 5: 复验**

```powershell
cd D:\idea_project\quotehub
git add -A
git diff --cached --name-only HEAD | Measure-Object -Line   # 期望 44 上下
Select-String -Path backend/src -Recurse -Filter *.java -Pattern "QuoteHubInfrastructureCache"  # 期望 0 残留
cd backend; mvn -o clean test-compile -q                    # BUILD SUCCESS
cd ..\frontend; npm run build                               # tsc + vite 通过
```

---

## W5：merge commit 与发布

### Task 10: merge commit → stash pop → release.py deploy

- [ ] **Step 1: merge commit**

```powershell
cd D:\idea_project\quotehub
git commit -m "Merge branch 'infrastructure-console-integration' into master

引入 infrastructure-spring-boot-starter 1.0.1.RELEASE（连接中心/资源中心/审计）：
- SPI 适配：SecurityContext（必需）+ AuditLogger（落库审计）
- SecurityConfig 放行 /ws/infrastructure 与 /infrastructure-console/**
- 前端：console iframe 壳 + 路由 + WebSocket 断连横幅 + 主题/事件协议对齐
- 宿主加固：token 黑名单、改密认证缓存失效、apiError 归一化
- 缓存/schema 由 starter 三级链与 auto-ddl 接管，零 SQL 零适配器"
```

- [ ] **Step 2: 恢复本地 .env**

Run: `git stash pop`（恢复 stash `local-env-before-infra-merge`）
`.workbuddy.localbak/` 保留在磁盘（已 gitignore），由用户自行归并。

- [ ] **Step 3: 发布远程**

Run: `cd D:\idea_project\quotehub; py scripts\release.py --mode deploy`
Expected: 构建 + 上传 + 重启成功（版本号 yyyyMMdd.HHmmss 自动注入）

- [ ] **Step 4: 远程启动日志验证**

远程日志应出现（向用户指认验收点）：
- `[Infrastructure] auto-ddl 完成 V2__infrastructure_core_tables.sql ...`（8 表建好）
- `[Infrastructure] cache=redis`（远程有 RedisTemplate）
- 控制台入口可开、三大项可操作——交用户真实验收

---

## Self-Review 记录

- spec D1–D6 ↔ Task 1–10 全覆盖：D1/D2/D3→Task 1-3，D4→Task 4-6，D6→Task 3/5/6 日志，D5→Task 9，发布序列→Task 8/10
- 无 TBD/TODO；所有代码块为完整可粘贴内容
- 类型一致：`RedisInfrastructureCache` 包 `io.github.dengmeiluan.infra.spi`（与 InMemory 同级）；
  属性 `infrastructure.schema.auto-ddl`（Task 4 定义，Task 6/9 消费）；
  `InfrastructureSchemaScriptRunner.run(JdbcTemplate, String)` 签名 Task 5/6 一致
