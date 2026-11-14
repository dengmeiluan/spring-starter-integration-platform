package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.model.NacosConfigMetadata;
import io.github.dengmeiluan.infra.security.AliyunCredentialDomain;

import java.util.List;

/**
 * Nacos 数据面客户端。
 *
 * <p><b>两类语义必须分开，不要再用一个方法承担</b>：
 * <ul>
 *   <li>{@link #listConfigs} / {@link #getConfigContent}：<b>连接语义</b>——只认
 *       {@code *_conn.*} 这一类连接配置（检索词写死、Data ID 过筛）。连接中心用它。</li>
 *   <li>{@link #browseConfigs} / {@link #readConfig}：<b>配置浏览语义</b>——任意 Data ID、
 *       检索词由调用方给、不过筛。服务配置中心用它。</li>
 * </ul>
 *
 * <p>2026-11-13 的教训：配置中心最初复用连接语义的方法，结果 {@code application.yml}
 * 这类真正的配置文件**一个都看不到**，而单元测试因为 mock 了本接口完全没发现。
 * 两类语义混在一个方法里，是这次事故的根因。
 */
public interface NacosDataPlaneClient {

    /** 连接语义：只列 {@code *_conn.*} 连接配置。 */
    List<NacosConfigMetadata> listConfigs(
            AliyunCredentialDomain domain,
            String serverAddress,
            String instanceId,
            String namespaceId,
            String group,
            int pageNum,
            int pageSize);

    /** 连接语义：只读 {@code *_conn.*} 连接配置。 */
    String getConfigContent(
            AliyunCredentialDomain domain,
            String serverAddress,
            String instanceId,
            String namespaceId,
            String group,
            String dataId);

    /**
     * 配置浏览语义：列任意 Data ID。
     *
     * @param dataIdPattern 数据面模糊检索词；{@code null} 或空表示「全部 Data ID」
     * @param limit         数据面单页上限（实现侧硬上限，超限抛参数错而不是静默截断）
     */
    List<NacosConfigMetadata> browseConfigs(
            AliyunCredentialDomain domain,
            String serverAddress,
            String instanceId,
            String namespaceId,
            String group,
            String dataIdPattern,
            int pageNum,
            int pageSize);

    /**
     * 与 {@link #browseConfigs} 同一条请求，但把数据面声明的总数一起带出来。
     *
     * <p>分页的调用方需要真实总数才能判断「还有没有下一页」。{@code totalCount} 为 -1
     * 表示数据面这次没给——**不得当成 0**（0 会被读成「一条都没有」）。
     */
    ConfigPage browseConfigPage(
            AliyunCredentialDomain domain,
            String serverAddress,
            String instanceId,
            String namespaceId,
            String group,
            String dataIdPattern,
            int pageNum,
            int pageSize);

    /** 一页配置 + 数据面声明的总数。 */
    interface ConfigPage {
        List<NacosConfigMetadata> getItems();

        /** 数据面声明的总数；-1 表示未提供（不可当成 0）。 */
        long getTotalCount();
    }

    /** 配置浏览语义：读任意 Data ID 原文。 */
    String readConfig(
            AliyunCredentialDomain domain,
            String serverAddress,
            String instanceId,
            String namespaceId,
            String group,
            String dataId);

    default List<NacosConfigMetadata> listConfigs(
            String serverAddress,
            String instanceId,
            String namespaceId,
            String group,
            int pageNum,
            int pageSize) {
        return listConfigs(AliyunCredentialDomain.TEST, serverAddress, instanceId,
                namespaceId, group, pageNum, pageSize);
    }

    default String getConfigContent(
            String serverAddress,
            String instanceId,
            String namespaceId,
            String group,
            String dataId) {
        return getConfigContent(AliyunCredentialDomain.TEST, serverAddress, instanceId,
                namespaceId, group, dataId);
    }
}
