package io.github.dengmeiluan.infra.web;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.dto.InfrastructureConfigBatchDeleteRequest;
import io.github.dengmeiluan.infra.dto.InfrastructureConfigBatchPublishRequest;
import io.github.dengmeiluan.infra.dto.InfrastructureConfigDeleteRequest;
import io.github.dengmeiluan.infra.dto.InfrastructureConfigPublishRequest;
import io.github.dengmeiluan.infra.dto.InfrastructureConfigRollbackRequest;
import io.github.dengmeiluan.infra.dto.InfrastructurePlatformLinkBatchDeleteRequest;
import io.github.dengmeiluan.infra.dto.InfrastructurePlatformLinkSaveRequest;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 写 body 未知字段必须 400，不许静默忽略（2026-11-23 全栈审计）。 */
public class StrictWriteBodyTests {

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    public void writeBodiesRejectUnknownFields() {
        assertRejects(mapper, InfrastructureConfigPublishRequest.class,
                "{\"namespaceId\":\"n\",\"dataId\":\"d\",\"content\":\"c\",\"baseMd5\":\"m\",\"typo\":1}");
        assertRejects(mapper, InfrastructureConfigDeleteRequest.class,
                "{\"namespaceId\":\"n\",\"dataId\":\"d\",\"typo\":1}");
        assertRejects(mapper, InfrastructureConfigRollbackRequest.class,
                "{\"namespaceId\":\"n\",\"dataId\":\"d\",\"nid\":1,\"expectedMd5\":\"m\",\"typo\":1}");
        assertRejects(mapper, InfrastructurePlatformLinkSaveRequest.class,
                "{\"platformGroup\":\"g\",\"linkName\":\"l\",\"environment\":\"qa\",\"url\":\"https://x\",\"typo\":1}");
        // 批量条目的未知字段同样 fail-closed（嵌套 @JsonAnySetter 不继承，必须逐类验证）。
        assertRejects(mapper, InfrastructureConfigBatchDeleteRequest.class,
                "{\"items\":[{\"namespaceId\":\"n\",\"dataId\":\"d\",\"typo\":1}]}");
        assertRejects(mapper, InfrastructureConfigBatchPublishRequest.class,
                "{\"items\":[{\"namespaceId\":\"n\",\"dataId\":\"d\",\"content\":\"c\",\"baseMd5\":\"m\",\"typo\":1}]}");
        assertRejects(mapper, InfrastructurePlatformLinkBatchDeleteRequest.class,
                "{\"ids\":[1],\"typo\":1}");
    }

    private static <T> void assertRejects(ObjectMapper mapper, Class<T> type, String json) {
        Exception ex = assertThrows(Exception.class, () -> mapper.readValue(json, type));
        String whole = String.valueOf(ex.getMessage()) + String.valueOf(ex.getCause());
        assertTrue(whole.contains("UNKNOWN_FIELD") || whole.contains("Unrecognized"),
                "未知字段未被拒绝：" + whole);
    }
}
