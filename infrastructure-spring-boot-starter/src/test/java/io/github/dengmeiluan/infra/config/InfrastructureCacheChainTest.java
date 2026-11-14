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
            .withBean("infrastructureDataSource", DataSource.class,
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
