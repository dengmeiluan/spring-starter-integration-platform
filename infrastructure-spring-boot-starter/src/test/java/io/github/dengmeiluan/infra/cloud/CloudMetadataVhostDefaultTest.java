package io.github.dengmeiluan.infra.cloud;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * AMQP/TDMQ vhost 缺省门禁（2026-11-28，生产实测）。
 *
 * <p>生产 `cloud-detail` 对真实队列返回 `CLOUD_API_FAILED`，消息是
 * `MissingVirtualHost : VirtualHost is mandatory for this action.`——资源级入口只有
 * 实例与队列名，没有 vhost 参数，必须默认 `"/"`（AMQP 的默认 vhost）。</p>
 *
 * <p>本门禁锁两件事：纯函数行为；以及两处 SDK 调用确实经过它（防止将来又直接传 null）。</p>
 */
class CloudMetadataVhostDefaultTest {

    private static final Path SERVICE = Paths.get(
            "src/main/java/io/github/dengmeiluan/infra/cloud/InfrastructureCloudMetadataService.java");

    @Test
    void blankVhostDefaultsToRoot() {
        assertEquals("/", InfrastructureCloudMetadataService.vhostOrDefault(null));
        assertEquals("/", InfrastructureCloudMetadataService.vhostOrDefault("   "));
    }

    @Test
    void explicitVhostIsPreserved() {
        assertEquals("/custom", InfrastructureCloudMetadataService.vhostOrDefault(" /custom "));
    }

    @Test
    void sdkCallsRouteThroughTheDefault() throws Exception {
        String src = new String(Files.readAllBytes(SERVICE), StandardCharsets.UTF_8);
        assertTrue(src.contains("client.listQueues(id, vhostOrDefault(virtualHost), limit)"),
                "AMQP queues 必须用 vhostOrDefault，否则生产回 MissingVirtualHost");
        assertTrue(src.contains("describeTrabbitServerlessQueues(id, vhostOrDefault(virtualHost)"),
                "TRABBIT queues 必须用 vhostOrDefault");
        assertTrue(src.contains("describeTrabbitServerlessConsumers(id, vhostOrDefault(virtualHost)"),
                "TRABBIT consumers 必须用 vhostOrDefault");
    }
}
