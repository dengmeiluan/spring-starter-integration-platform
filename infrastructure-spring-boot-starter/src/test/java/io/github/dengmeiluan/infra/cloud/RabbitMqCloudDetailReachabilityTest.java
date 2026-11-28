package io.github.dengmeiluan.infra.cloud;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * RabbitMQ 资源实时面板可达性门禁（2026-11-28）。
 *
 * <p>两个缺陷同时存在才让 RabbitMQ 资源「永远打不开实时面板」，而单看任一文件都像正常：
 * <ol>
 *   <li>{@code ALL_CANDIDATES} 只有 ROCKETMQ5/ONS/ALIKAFKA/TROCKET/CKAFKA——
 *       而 {@code orderedByInstance} 明明写了 {@code amqp-*} → AMQP 的排序分支，
 *       排到一个不存在的候选上，空转；</li>
 *   <li>{@code defaultOperation} 只认 CONSUMER_GROUP，QUEUE 落到 {@code topic-detail}，
 *       而 AMQP/TRABBIT 都没有该操作。</li>
 * </ol>
 *
 * <p>用源码派生断言（同仓 CarrierWhitelistRequiresWriterTest 手法）：候选表与默认操作
 * 都是私有实现细节，直接读源码字符串比反射更能表达「这条链路必须存在」。
 */
class RabbitMqCloudDetailReachabilityTest {

    private static final Path SERVICE = Paths.get(
            "src/main/java/io/github/dengmeiluan/infra/cloud/InfrastructureResourceCloudDetailService.java");

    @Test
    void amqpAndTrabbitAreInCandidateTable() throws IOException {
        String src = new String(Files.readAllBytes(SERVICE), StandardCharsets.UTF_8);
        List<String> missing = new ArrayList<>();
        if (!src.matches("(?s).*new String\\[\\]\\{\"aliyun\", \"AMQP\"\\}.*")) {
            missing.add("aliyun/AMQP");
        }
        if (!src.matches("(?s).*new String\\[\\]\\{\"tencent\", \"TRABBIT\"\\}.*")) {
            missing.add("tencent/TRABBIT");
        }
        assertTrue(missing.isEmpty(),
                "RabbitMQ 的云候选缺失，资源永远试不到：" + missing);
    }

    @Test
    void queueResourceDefaultsToQueuesOperation() throws IOException {
        String src = new String(Files.readAllBytes(SERVICE), StandardCharsets.UTF_8);
        int i = src.indexOf("private static String defaultOperation");
        assertTrue(i > 0, "找不到 defaultOperation——本门禁依赖它存在");
        String body = src.substring(i, Math.min(src.length(), i + 700));
        assertTrue(body.contains("\"QUEUE\".equals(resourceType)") && body.contains("\"queues\""),
                "QUEUE 资源的默认操作必须是 queues；落到 topic-detail 时 AMQP/TRABBIT 都没有该操作");
    }
}
