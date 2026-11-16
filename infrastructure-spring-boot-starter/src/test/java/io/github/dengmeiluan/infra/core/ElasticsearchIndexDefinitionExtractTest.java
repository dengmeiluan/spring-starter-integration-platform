package io.github.dengmeiluan.infra.core;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * 1.0.19：ES 索引完整定义提取（mappings+settings 子树 + 服务端 pretty-print）。
 * 用户实测痛点：mapping 单行压缩不可读、settings 缺失。
 */
public class ElasticsearchIndexDefinitionExtractTest {

    private final DefaultInfrastructureElasticsearchCatalogDataPlane dataPlane =
            new DefaultInfrastructureElasticsearchCatalogDataPlane();

    @Test
    public void extractsMappingsAndSettingsAsPrettyJson() {
        String body = "{\"orders-2026\":{"
                + "\"aliases\":{},"
                + "\"mappings\":{\"properties\":{\"id\":{\"type\":\"keyword\"}}},"
                + "\"settings\":{\"index\":{\"number_of_shards\":\"2\",\"number_of_replicas\":\"1\"}}"
                + "}}";
        String definition = dataPlane.extractDefinition(body, "orders-2026");

        // mappings 与 settings 都在
        assertTrue(definition.contains("\"mappings\""));
        assertTrue(definition.contains("\"settings\""));
        assertTrue(definition.contains("number_of_shards"));
        // pretty-print：多行 + 缩进（单行压缩形态不得回归）
        assertTrue("pretty json must be multi-line", definition.split("\n").length > 5);
        assertTrue(definition.contains("\n"));
        // aliases 不进定义（噪音维度，不属于结构定义）
        assertTrue(!definition.contains("\"aliases\""));
    }

    @Test
    public void returnsNullForMissingIndexOrEmptyDefinition() {
        assertNull(dataPlane.extractDefinition("{\"other\":{}}", "orders-2026"));
        assertNull(dataPlane.extractDefinition("{\"orders-2026\":{\"aliases\":{}}}", "orders-2026"));
        assertNull(dataPlane.extractDefinition("not-json", "orders-2026"));
        assertNull(dataPlane.extractDefinition(null, "orders-2026"));
    }

    @Test
    public void keepsMappingsOnlyWhenSettingsAbsent() {
        String body = "{\"orders-2026\":{\"mappings\":{\"properties\":{}}}}";
        String definition = dataPlane.extractDefinition(body, "orders-2026");
        assertTrue(definition.contains("\"mappings\""));
        assertTrue(!definition.contains("\"settings\""));
    }
}
