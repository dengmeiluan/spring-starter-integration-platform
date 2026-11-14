package io.github.dengmeiluan.infra.config;

import org.junit.Test;

import java.sql.SQLException;

import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * pg_search 扩展探针（规格 D7 fail-fast）：纯函数 {@code requirePgSearch} 直调覆盖四语义——
 * ① 版本缺失（NULL）→ IllegalStateException 且 message 含 CREATE EXTENSION 安装指引
 * 与 infrastructure.datasource 连接指引；② 探针查询 SQLException → 归因为连接配置问题；
 * ③ 版本在场 → 放行；④ NULL 查询（flyway/auto-ddl 双关）→ 跳过不抛。
 */
public class InfrastructurePgSearchGuardTest {

    @Test
    public void throwsWithInstallHintWhenExtensionMissing() {
        try {
            InfrastructurePgSearchGuard.requirePgSearch(() -> null);
            fail("pg_search 版本缺失应抛 IllegalStateException");
        } catch (IllegalStateException expected) {
            String message = String.valueOf(expected.getMessage());
            assertTrue("message 应含安装指引 CREATE EXTENSION pg_search，实际：" + message,
                    message.contains("CREATE EXTENSION pg_search"));
            assertTrue("message 应含连接配置指引 infrastructure.datasource，实际：" + message,
                    message.contains("infrastructure.datasource"));
        }
    }

    @Test
    public void throwsWithConnectionHintWhenProbeQueryFails() {
        try {
            InfrastructurePgSearchGuard.requirePgSearch(() -> {
                throw new SQLException("pg_extension 不存在");
            });
            fail("探针查询失败应抛 IllegalStateException");
        } catch (IllegalStateException expected) {
            assertTrue("查询失败 message 应可归因到 infrastructure.datasource.* 连接配置，实际："
                            + expected.getMessage(),
                    String.valueOf(expected.getMessage()).contains("infrastructure.datasource"));
        }
    }

    @Test
    public void passesWhenExtensionVersionPresent() {
        InfrastructurePgSearchGuard.requirePgSearch(() -> "0.22.6");
    }

    @Test
    public void skipsWhenProbeDisabled() {
        // NULL 查询 = 跳过语义（flyway 与 auto-ddl 双关时探针不装配查询）
        InfrastructurePgSearchGuard.requirePgSearch(null);
    }
}
