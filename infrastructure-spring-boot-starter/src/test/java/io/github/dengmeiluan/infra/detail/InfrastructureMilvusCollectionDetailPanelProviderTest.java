package io.github.dengmeiluan.infra.detail;

import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogException;
import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceType;
import io.github.dengmeiluan.infra.catalog.InfrastructureSource;
import io.github.dengmeiluan.infra.catalog.InfrastructureVerificationTarget;
import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionResolver;
import io.github.dengmeiluan.infra.core.MilvusCatalogDataPlane;
import io.github.dengmeiluan.infra.model.ResolvedInfrastructureConnection;
import io.github.dengmeiluan.infra.model.SecretState;
import io.github.dengmeiluan.infra.model.SourceLocator;
import io.github.dengmeiluan.infra.vo.InfrastructureResourcePanelVO;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Milvus collection 面板：加载状态/行数/维度 + schema 字段子表、凭据回退、fail-closed。 */
class InfrastructureMilvusCollectionDetailPanelProviderTest {

    private static final SourceLocator LOCATOR = new SourceLocator(
            "connection-milvus", "self-qa", "cn-shanghai", "mse-milvus",
            "qa-milvus-nacos", "qa", "qa", "public",
            "milvus_conn.properties", "PROPERTIES", "VECTOR_DATABASE", "MILVUS");

    @Test
    void buildsCollectionKvAndSchemaSections() {
        Map<String, Map<String, String>> data = stubData();
        InfrastructureResourcePanelVO panels = provider(
                dataPlane(data, "Loaded")).buildPanels(source(), target());
        assertEquals("MILVUS_COLLECTION", panels.getPanelKind());
        assertEquals(2, panels.getSections().size());

        InfrastructureResourcePanelVO.Section collection = panels.getSections().get(0);
        Map<String, String> kv = new LinkedHashMap<>();
        collection.getEntries().forEach(entry -> kv.put(entry.getLabel(), entry.getValue()));
        assertEquals("已加载（可检索）", kv.get("加载状态"));
        assertEquals(InfrastructureResourcePanelVO.EntryState.OK,
                collection.getEntries().stream()
                        .filter(entry -> entry.getLabel().equals("加载状态"))
                        .findFirst().get().getState());
        assertEquals("1,234", kv.get("行数"));
        assertEquals("768", kv.get("向量维度"));

        InfrastructureResourcePanelVO.Section schema = panels.getSections().get(1);
        assertEquals(2, schema.getRows().size());
        assertEquals(Arrays.asList("id", "Int64", "—", "是"), schema.getRows().get(0));
        assertEquals(Arrays.asList("embedding", "FloatVector", "768", "—"),
                schema.getRows().get(1));
    }

    @Test
    void unloadedCollectionIsWarnState() {
        InfrastructureResourcePanelVO.Section collection = provider(
                dataPlane(stubData(), "Unloaded")).buildPanels(source(), target())
                .getSections().get(0);
        assertEquals("未加载", collection.getEntries().stream()
                .filter(entry -> entry.getLabel().equals("加载状态"))
                .findFirst().get().getValue());
        assertEquals(InfrastructureResourcePanelVO.EntryState.WARN,
                collection.getEntries().stream()
                        .filter(entry -> entry.getLabel().equals("加载状态"))
                        .findFirst().get().getState());
    }

    @Test
    void allSourcesUnavailableDegradesHonestly() {
        InfrastructureResourcePanelVO.Section collection = provider(
                dataPlane(new LinkedHashMap<>(), null))
                .buildPanels(source(), target()).getSections().get(0);
        assertTrue(collection.getEntries().stream().anyMatch(
                entry -> entry.getState() == InfrastructureResourcePanelVO.EntryState.WARN));
    }

    @Test
    void missingLocatorFailsClosed() {
        InfrastructureSource broken = InfrastructureSource.builder()
                .providerType(io.github.dengmeiluan.infra.catalog.InfrastructureProviderType.NACOS)
                .environment("qa").productType(InfrastructureProductType.MILVUS)
                .instanceId("mse-milvus").safeAttributes(Collections.emptyMap())
                .build();
        InfrastructureCatalogException exception = assertThrows(
                InfrastructureCatalogException.class,
                () -> provider(dataPlane(stubData(), "Loaded"))
                        .buildPanels(broken, target()));
        assertEquals(InfrastructureCatalogErrorCode.SOURCE_DISABLED,
                exception.getErrorCode());
    }

    @Test
    void nonCollectionTargetUnsupported() {
        InfrastructureVerificationTarget badTarget =
                InfrastructureVerificationTarget.builder()
                        .resourceKey("k").productType(InfrastructureProductType.MILVUS)
                        .resourceType(InfrastructureResourceType.INSTANCE)
                        .resourceName("mse-milvus").parentPath(null).build();
        assertThrows(UnsupportedOperationException.class,
                () -> provider(dataPlane(stubData(), "Loaded"))
                        .buildPanels(source(), badTarget));
    }

    private static Map<String, Map<String, String>> stubData() {
        Map<String, Map<String, String>> data = new LinkedHashMap<>();
        Map<String, String> row = new LinkedHashMap<>();
        row.put("name", "aigc_embedding");
        row.put("rowCount", "1234");
        row.put("dimension", "768");
        data.put("aigc_embedding", row);
        return data;
    }

    /** dataPlane stub：详列只返回单 collection 行，loadState 可控。 */
    private static MilvusCatalogDataPlane dataPlane(
            Map<String, Map<String, String>> rowsByCollection, String loadState) {
        return new MilvusCatalogDataPlane() {
            @Override
            public List<String> listCollections(
                    String baseUri, String username, char[] password, int timeoutSeconds) {
                return Collections.singletonList("aigc_embedding");
            }

            @Override
            public List<Map<String, String>> listCollectionsDetailed(
                    String baseUri, String username, char[] password, int timeoutSeconds) {
                return rowsByCollection.isEmpty()
                        ? Collections.emptyList()
                        : Collections.singletonList(rowsByCollection.values().iterator().next());
            }

            @Override
            public List<Map<String, String>> describeCollectionFields(
                    String baseUri, String username, char[] password, int timeoutSeconds,
                    String collectionName) {
                Map<String, String> id = new LinkedHashMap<>();
                id.put("field", "id");
                id.put("type", "Int64");
                id.put("dimension", "—");
                id.put("primary", "是");
                Map<String, String> vector = new LinkedHashMap<>();
                vector.put("field", "embedding");
                vector.put("type", "FloatVector");
                vector.put("dimension", "768");
                vector.put("primary", "");
                return Arrays.asList(id, vector);
            }

            @Override
            public String getLoadState(
                    String baseUri, String username, char[] password, int timeoutSeconds,
                    String collectionName) {
                return loadState;
            }
        };
    }

    private static InfrastructureMilvusCollectionDetailPanelProvider provider(MilvusCatalogDataPlane plane) {
        return new InfrastructureMilvusCollectionDetailPanelProvider(plane, resolver(),
                new InfrastructureModuleProperties());
    }

    private static InfrastructureConnectionResolver resolver() {
        return new InfrastructureConnectionResolver() {
            @Override
            public List<SourceLocator> discoverSources(
                    io.github.dengmeiluan.infra.dto.InfrastructureConnectionQuery query) {
                return Collections.emptyList();
            }

            @Override
            public <T> T withResolvedConnection(
                    SourceLocator locator,
                    java.util.function.Function<ResolvedInfrastructureConnection, T> callback) {
                Map<String, String> safe = new LinkedHashMap<>();
                safe.put("endpointHost", "milvus.example.invalid");
                safe.put("proxyPort", "19530");
                safe.put("rwUser", "root");
                return callback.apply(new ResolvedInfrastructureConnection(
                        locator, "Milvus", "milvus.example.invalid:19530", "root",
                        SecretState.AVAILABLE, "SUCCESS", null, safe,
                        Collections.singletonMap("rw_passwd", "pw"),
                        Collections.emptyMap()));
            }
        };
    }

    private static InfrastructureSource source() {
        return InfrastructureSource.builder()
                .providerType(io.github.dengmeiluan.infra.catalog.InfrastructureProviderType.NACOS)
                .environment("qa").regionId("cn-shanghai")
                .productType(InfrastructureProductType.MILVUS)
                .registrationAlias("qa-milvus-nacos").instanceId("mse-milvus")
                .instanceName("mse-milvus").namespaceId("public")
                .group("qa").dataId("milvus_conn.properties")
                .connectionLocator(LOCATOR)
                .safeAttributes(Collections.emptyMap())
                .build();
    }

    private static InfrastructureVerificationTarget target() {
        return InfrastructureVerificationTarget.builder()
                .resourceKey("k").productType(InfrastructureProductType.MILVUS)
                .resourceType(InfrastructureResourceType.COLLECTION)
                .resourceName("aigc_embedding").parentPath(null).build();
    }
}
