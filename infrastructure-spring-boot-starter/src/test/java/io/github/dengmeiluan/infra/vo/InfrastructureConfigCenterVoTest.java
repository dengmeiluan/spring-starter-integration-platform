package io.github.dengmeiluan.infra.vo;

import io.github.dengmeiluan.infra.catalog.InfrastructureConfigCenterErrorCode;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InfrastructureConfigCenterVoTest {

    @Test
    void namespaceVoCarriesScopeSoCallersKnowIfTheySeeEverything() {
        InfrastructureConfigNamespaceVO vo = InfrastructureConfigNamespaceVO.builder()
                .namespaceId("n1").namespaceName("qa").environment("qa")
                .configCount(12).scope("REGISTERED").build();
        assertEquals("REGISTERED", vo.getScope());
        assertEquals(12, vo.getConfigCount());
    }

    @Test
    void unknownSizeStaysNullInsteadOfBecomingZero() {
        InfrastructureConfigEntryVO entry = InfrastructureConfigEntryVO.builder()
                .dataId("a.properties").group("DEFAULT_GROUP").format("PROPERTIES")
                .publicGroup(true).sizeBytes(null).build();
        assertNull(entry.getSizeBytes(), "未知大小必须是 null，0 字节是另一个含义");
    }

    @Test
    void contentVoStatesTruncationExplicitly() {
        InfrastructureConfigContentVO content = InfrastructureConfigContentVO.builder()
                .namespaceId("n1").group("DEFAULT_GROUP").dataId("a.yml")
                .format("YAML").content("x").sizeBytes(1L).truncated(true).publicGroup(false).build();
        assertTrue(content.isTruncated());
    }

    @Test
    void errorCodesAreStableIdentifiers() {
        assertEquals("NAMESPACE_NOT_VISIBLE", InfrastructureConfigCenterErrorCode.NAMESPACE_NOT_VISIBLE.getCode());
        assertEquals("DATA_PLANE_TIMEOUT", InfrastructureConfigCenterErrorCode.DATA_PLANE_TIMEOUT.getCode());
        assertEquals("CONFIG_NOT_FOUND", InfrastructureConfigCenterErrorCode.CONFIG_NOT_FOUND.getCode());
    }
}
