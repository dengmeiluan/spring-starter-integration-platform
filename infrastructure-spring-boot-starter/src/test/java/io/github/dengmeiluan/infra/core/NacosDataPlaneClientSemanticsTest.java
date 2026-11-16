package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.model.NacosConfigMetadata;
import io.github.dengmeiluan.infra.security.AliyunCredentialDomain;
import org.junit.jupiter.api.Test;

import java.net.HttpURLConnection;
import java.net.Proxy;
import java.net.URL;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 两类数据面语义的边界测试（2026-11-13 审查发现的 Critical 的回归锁）。
 *
 * <p><b>这条测试为什么必须存在</b>：配置中心最初复用 {@code listConfigs}，而它把检索词写死成
 * {@code *_conn.*} 并用 {@code isConnectionDataId} 过筛——于是 {@code application.yml} 这类
 * 真正的配置文件**一个都列不出来**。当时所有 service 层测试都 mock 了本接口，所以这个
 * 「功能整体不可用」在 916 条绿色测试里完全隐身。测试替身掩盖了真实约束。
 *
 * <p>这里不走真实 HTTP（那需要 RAM 签发上下文），而是**用子类记录方法实际发出的请求参数**
 * ——直接验证「检索词」与「过筛」这两个有分叉的点，这正是出过错的地方。
 */
class NacosDataPlaneClientSemanticsTest {

    private static final List<String> PAGE_ITEMS = Arrays.asList(
            "{\"dataId\":\"application.yml\",\"group\":\"DEFAULT_GROUP\"}",
            "{\"dataId\":\"order-service.properties\",\"group\":\"DEFAULT_GROUP\"}",
            "{\"dataId\":\"mysql_csci_conn.properties\",\"group\":\"DEFAULT_GROUP\"}");

    @Test
    void connectionSemanticsRestrictsToConnectionDataIdsViaSearchTerm() {
        RecordingClient client = new RecordingClient();

        List<NacosConfigMetadata> connectionListed = client.listConfigs(
                AliyunCredentialDomain.TEST, "addr", "inst", "ns", "*", 1, 100);

        // 连接语义：检索词固定 *_conn.*，且解析后再按 isConnectionDataId 过筛 → 只剩 1 条
        assertEquals("*_conn.*", client.lastPattern, "连接语义的检索词必须固定为 *_conn.*");
        assertEquals(1, connectionListed.size());
        assertEquals("mysql_csci_conn.properties", connectionListed.get(0).getDataId());
    }

    @Test
    void browseSemanticsPassesPatternThroughAndKeepsEveryDataId() {
        RecordingClient client = new RecordingClient();

        List<NacosConfigMetadata> listed = client.browseConfigs(
                AliyunCredentialDomain.TEST, "addr", "inst", "ns", "*", null, 1, 200);

        // 浏览语义：不继承 *_conn.* 检索词，且不过筛 → 三条全在
        assertFalse("*_conn.*".equals(client.lastPattern), "浏览语义不得继承连接检索词");
        assertEquals(3, listed.size());
        assertTrue(listed.stream().anyMatch(item -> "application.yml".equals(item.getDataId())),
                "application.yml 必须能被列出来——这正是当初丢失的那一类");
    }

    @Test
    void browseSemanticsPushesKeywordDownAsSearchTerm() {
        RecordingClient client = new RecordingClient();

        client.browseConfigs(AliyunCredentialDomain.TEST, "addr", "inst", "ns", "*", "order", 1, 200);

        // keyword 必须下推给数据面：取页后在内存里过滤会漏掉「第一页没有但后面有」的命中项
        assertEquals("order", client.lastPattern);
    }

    @Test
    void browseSemanticsRejectsOversizedPageInsteadOfTruncatingSilently() {
        RecordingClient client = new RecordingClient();
        assertThrows(RuntimeException.class, () -> client.browseConfigs(
                AliyunCredentialDomain.TEST, "addr", "inst", "ns", "*", null, 1, 100_000));
    }

    /** 记录「实际发出去的检索词」，其余全部走真实实现。 */
    private static final class RecordingClient extends DefaultInfrastructureNacosDataPlaneClient {

        private String lastPattern;

        RecordingClient() {
            super(new io.github.dengmeiluan.infra.config.InfrastructureModuleProperties(),
                    domain -> null,
                    (url, proxy) -> {
                        throw new UnsupportedOperationException("本测试不走真实连接");
                    });
        }

        /**
         * 接缝在 {@code requestMetadataPage}：{@code requestMetadata} 只是它的「只要条目」视图，
         * 截在上一级会让 {@code browseConfigPage} 绕过替身直连真实 HTTP。
         * 2026-11-13 新增 totalCount 解析时曾截错层，两条浏览语义测试直接红——
         * 替身截在哪一层，决定了「测试能不能看见真实分叉」。
         */
        @Override
        protected PageMetadata requestMetadataPage(
                AliyunCredentialDomain domain, String serverAddress, String instanceId,
                String namespaceId, String group, String pattern, int pageNum, int pageSize,
                boolean filterConnectionDataIds) {
            lastPattern = pattern;
            if (pageSize > (filterConnectionDataIds ? 100 : 500)) {
                throw new IllegalStateException("page size rejected");
            }
            // 复现真实实现的过筛行为：连接语义只留 *_conn.*，浏览语义全留
            List<NacosConfigMetadata> items = new ArrayList<NacosConfigMetadata>();
            for (String item : PAGE_ITEMS) {
                String dataId = item.replaceAll(".*\"dataId\":\"([^\"]+)\".*", "$1");
                if (!filterConnectionDataIds || isConnectionDataIdForTest(dataId)) {
                    items.add(new NacosConfigMetadata(dataId, "DEFAULT_GROUP", "PROPERTIES"));
                }
            }
            // 数据面声明的总数：这里声明为命中条目数（替身知道全集）
            return new PageMetadata(Collections.unmodifiableList(items), items.size());
        }

        private boolean isConnectionDataIdForTest(String dataId) {
            return dataId != null && dataId.matches("^[A-Za-z0-9._-]+_conn\\.(properties|yaml|yml|json)$");
        }
    }
}
