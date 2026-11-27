package io.github.dengmeiluan.infra.cloud;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.config.InfrastructureCloudApiProperties;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 云 OpenAPI 兜底服务的门控与参数校验（2026-11-27）。真实云调用在发布后由 MCP 生产巡检验证。
 */
class InfrastructureCloudMetadataServiceTest {

    private static InfrastructureCloudMetadataService service(boolean configuredTencentTest) {
        InfrastructureCloudApiProperties props = new InfrastructureCloudApiProperties();
        if (configuredTencentTest) {
            props.getTencent().getTest().setEnabled(true);
            props.getTencent().getTest().setAccessKeyId("ak");
            props.getTencent().getTest().setAccessKeySecret("sk");
        }
        return new InfrastructureCloudMetadataService(props, new ObjectMapper());
    }

    @Test
    void availabilityReportsFourDomainsWithoutSecrets() {
        Map<String, Object> out = service(false).availability();
        @SuppressWarnings("unchecked")
        Map<String, Object> aliyun = (Map<String, Object>) out.get("aliyun");
        @SuppressWarnings("unchecked")
        Map<String, Object> tencent = (Map<String, Object>) out.get("tencent");
        assertEquals(Boolean.FALSE, aliyun.get("testConfigured"));
        assertEquals(Boolean.FALSE, aliyun.get("prodConfigured"));
        assertEquals(Boolean.FALSE, tencent.get("testConfigured"));
        assertFalse(String.valueOf(out).contains("secret"));
    }

    @Test
    void unconfiguredDomainReturnsStructuredUnavailable() {
        Map<String, Object> args = new LinkedHashMap<String, Object>();
        args.put("region", "ap-shanghai");
        Map<String, Object> out = service(false).query("tencent", "TROCKET", "instances", args);
        assertEquals(Boolean.FALSE, out.get("available"));
        assertEquals("CLOUD_API_NOT_CONFIGURED", out.get("code"));
        assertTrue(String.valueOf(out.get("hint")).contains("infrastructure.cloud-api"));
    }

    @Test
    void invalidRegionOrMissingInstanceIsRejectedBeforeAnyCall() {
        Map<String, Object> bad = new LinkedHashMap<String, Object>();
        bad.put("region", "CN Shanghai; rm -rf");
        assertThrows(IllegalArgumentException.class,
                () -> service(false).query("tencent", "TROCKET", "instances", bad));
        Map<String, Object> noInstance = new LinkedHashMap<String, Object>();
        noInstance.put("region", "ap-shanghai");
        assertThrows(IllegalArgumentException.class,
                () -> service(false).query("tencent", "TROCKET", "topics", noInstance));
    }

    @Test
    void consumerLagRequiresGroupBeforeAnyCall() {
        Map<String, Object> noGroup = new LinkedHashMap<String, Object>();
        noGroup.put("region", "cn-shanghai");
        noGroup.put("instanceId", "rmq-cn-1");
        assertThrows(IllegalArgumentException.class,
                () -> service(false).query("aliyun", "ROCKETMQ5", "consumer-lag", noGroup));
    }

    @Test
    void ckafkaTopicDetailRequiresTopicBeforeAnyCall() {
        Map<String, Object> noTopic = new LinkedHashMap<String, Object>();
        noTopic.put("region", "ap-shanghai");
        noTopic.put("instanceId", "ckafka-1");
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> service(false).query("tencent", "CKAFKA", "topic-detail", noTopic));
        assertTrue(error.getMessage().contains("topic"));
    }

    @Test
    void environmentSelectsProdDomain() {
        InfrastructureCloudApiProperties props = new InfrastructureCloudApiProperties();
        props.getTencent().getProd().setEnabled(true);
        props.getTencent().getProd().setAccessKeyId("pk");
        props.getTencent().getProd().setAccessKeySecret("ps");
        InfrastructureCloudMetadataService svc = new InfrastructureCloudMetadataService(props, new ObjectMapper());
        Map<String, Object> args = new LinkedHashMap<String, Object>();
        args.put("region", "ap-shanghai");
        args.put("environment", "prd");
        // prod 域已配置 → 会进入 dispatch；本地不可达时应回 CLOUD_API_FAILED 而不是 NOT_CONFIGURED
        Map<String, Object> out = svc.query("tencent", "TROCKET", "instances", args);
        assertEquals(Boolean.TRUE, out.get("available"));
        assertFalse("CLOUD_API_NOT_CONFIGURED".equals(out.get("code")));
    }
}
