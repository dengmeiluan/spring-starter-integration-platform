package io.github.dengmeiluan.infra.scanner;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 2026-11-30 生产脏例回归（用户截图：资源中心出现十六进制表名与环境变量样队列名）。
 *
 * <p>两类都不是解析器编造，而是**真实存在但不属于业务目录**的数据：</p>
 * <ul>
 *   <li>腾讯 DTS 同步内部 schema {@code __dst__tencentdb__sync_*} 下的哈希名关系（2420 行）；</li>
 *   <li>云实例上真实声明成 {@code ${rabbitmq.queue.x}} 的未解析占位符队列（2 行）。</li>
 * </ul>
 */
class DirtyMetadataFiltersTest {

    @Test
    void tencentDtsInternalSchemaIsSystemNoise() {
        assertTrue(InfrastructureDatabaseResourceScanner.postgresSystem(
                "__dst__tencentdb__sync_myzk48vd"),
                "腾讯 DTS 同步影子 schema 必须按系统噪声排除");
        assertTrue(InfrastructureDatabaseResourceScanner.postgresSystem("pg_toast_123"));
        assertFalse(InfrastructureDatabaseResourceScanner.postgresSystem("public"),
                "业务 schema 不得被误伤");
        assertFalse(InfrastructureDatabaseResourceScanner.postgresSystem("__dst_business"));
    }

    @Test
    void unresolvedPlaceholderQueueNameIsRejected() {
        assertTrue(InfrastructureRabbitMqResourceScanner.placeholderName(
                "${rabbitmq.queue.work-dist}"));
        assertTrue(InfrastructureRabbitMqResourceScanner.placeholderName(" ${x} "));
        assertFalse(InfrastructureRabbitMqResourceScanner.placeholderName("queue.order.created"),
                "正常队列名不得被误伤");
        assertFalse(InfrastructureRabbitMqResourceScanner.placeholderName("a${b}c"));
    }
}
