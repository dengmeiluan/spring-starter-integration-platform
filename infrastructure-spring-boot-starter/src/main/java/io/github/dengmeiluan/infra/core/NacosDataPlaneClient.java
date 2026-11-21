package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.model.NacosConfigMetadata;
import io.github.dengmeiluan.infra.model.NacosConfigHistoryItem;
import io.github.dengmeiluan.infra.model.NacosConfigListenerItem;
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

    /**
     * 配置发布语义（2026-11-21，配置写路径）：带 CAS 乐观锁地发布一份配置原文。
     *
     * <p>POST 同一个 {@code /nacos/v1/cs/configs} 端点，表单参数
     * {@code dataId/group/tenant(=namespaceId)/content/type/casMd5}。结果判定：
     * <ul>
     *   <li>2xx 且响应体为 {@code true} → 发布成功，返回响应体；</li>
     *   <li>2xx 且响应体为 {@code false} → casMd5 未命中（远端已被别人改），
     *       抛 {@code InfrastructureConfigCenterException(PUBLISH_CONFLICT)}；</li>
     *   <li>HTTP 400 → 该数据面不认识 casMd5 参数（能力缺失）——fail-closed 抛
     *       {@code PUBLISH_REJECTED}，<b>绝不</b>去掉 casMd5 裸发重试（那等于无锁覆盖写）；</li>
     *   <li>其余非 2xx / 响应形态不对 → {@code PUBLISH_REJECTED}。</li>
     * </ul>
     *
     * @param type   配置格式（properties/yaml/json…）；null/空表示不带 type 参数（数据面自推）
     * @param casMd5 发布前置条件：远端当前内容的 MD5；不满足即拒绝（绝不裸发）
     */
    String publishConfig(
            AliyunCredentialDomain domain,
            String serverAddress,
            String instanceId,
            String namespaceId,
            String group,
            String dataId,
            String content,
            String type,
            String casMd5);

    /**
     * 配置删除语义（2026-11-21 波10 DELETE 链）：HTTP <b>DELETE</b> 打同一个
     * {@code /nacos/v1/cs/configs} 端点，坐标走 query 三参（dataId/group/tenant）。
     *
     * <p>Nacos v1 DELETE <b>没有 casMd5</b>——乐观锁只能由调用方（service 层）先重读
     * 远端原文做 MD5 比对再下发删除（比对与删除之间有 TOCTOU 窗口，见 service 的
     * deleteConfig javadoc）。结果判定：
     * <ul>
     *   <li>2xx 且响应体为 {@code true} → 删除成功（Nacos v1 DELETE 幂等：配置已
     *       不存在也回 true），返回响应体；</li>
     *   <li>响应体 {@code false} / 其余非 2xx / 响应形态不对（如网关落到登录页
     *       HTML）→ {@code DELETE_REJECTED}——删除面没有「冲突」家族（无 casMd5
     *       可比对），一切失败如实抛，<b>绝不</b>静默当成功（「没删掉」被读成
     *       「删掉了」是事故）。</li>
     * </ul>
     */
    String deleteConfig(
            AliyunCredentialDomain domain,
            String serverAddress,
            String instanceId,
            String namespaceId,
            String group,
            String dataId);

    /**
     * 配置历史语义：列某份配置的变更版本记录（不含原文）。
     *
     * <p><b>数据面能力探测</b>：Nacos v1 的 history 端点在 MSE 数据面上是否开放不确定。
     * 实现约定：端点可达即返回记录；不可达（404 / 无权限 / 非 200 / 响应形态不对）一律抛
     * {@code InfrastructureConfigCenterException(HISTORY_NOT_AVAILABLE)}——调用方必须把
     * 它如实呈现为「该数据面不支持历史查询」，<b>绝不</b>catch 成空列表伪造「没有历史」。
     */
    List<NacosConfigHistoryItem> listConfigHistory(
            AliyunCredentialDomain domain,
            String serverAddress,
            String instanceId,
            String namespaceId,
            String group,
            String dataId,
            int pageNum,
            int pageSize);

    /**
     * 与 {@link #listConfigHistory} 同一条请求，但把数据面声明的总数/页数一起带出
     * （对齐 {@link #browseConfigPage} 的判例：分页调用方需要真实总数才能判断
     * 「还有没有下一页」）。{@code totalCount} / {@code pagesAvailable} 为 -1 表示
     * 数据面这次没给——不得当成 0。
     */
    ConfigHistoryPage listConfigHistoryPage(
            AliyunCredentialDomain domain,
            String serverAddress,
            String instanceId,
            String namespaceId,
            String group,
            String dataId,
            int pageNum,
            int pageSize);

    /**
     * 配置历史语义：按历史记录 id（{@code nid}，来自 {@link #listConfigHistory} 的
     * 条目）取该版本的原文。能力探测语义同 {@link #listConfigHistory}。
     */
    String getConfigHistoryContent(
            AliyunCredentialDomain domain,
            String serverAddress,
            String instanceId,
            String namespaceId,
            String group,
            String dataId,
            long nid);

    /**
     * 监听者语义：查某份配置当前的监听客户端列表（2026-11-20）——「改了配置，
     * 哪些实例还没收到」的第一手事实。
     *
     * <p><b>数据面能力探测</b>（判例同 {@link #listConfigHistory}）：Nacos v1 监听端点
     * （/nacos/v1/cs/listener）在 MSE 上是否开放、认 GET 还是 POST 都不确定。
     * 实现约定：先 GET、405 再 POST；一切非 200 / 响应形态不对一律抛
     * {@code InfrastructureConfigCenterException(LISTENER_NOT_AVAILABLE)}——调用方必须
     * 把它如实呈现为「该数据面不支持监听者查询」，<b>绝不</b>catch 成空列表伪造
     * 「没有实例在监听」（那会把推送故障误判成正常）。字段按实际响应防御性解析，
     * 缺失保留 null。
     */
    List<NacosConfigListenerItem> listConfigListeners(
            AliyunCredentialDomain domain,
            String serverAddress,
            String instanceId,
            String namespaceId,
            String group,
            String dataId);

    /** 一页历史记录 + 数据面声明的总数/页数（-1 表示未提供，不可当成 0）。 */
    interface ConfigHistoryPage {
        List<NacosConfigHistoryItem> getItems();

        /** 数据面声明的总条数；-1 表示未提供。 */
        long getTotalCount();

        /** 数据面声明的总页数；-1 表示未提供。 */
        int getPagesAvailable();
    }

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

    default String publishConfig(
            String serverAddress,
            String instanceId,
            String namespaceId,
            String group,
            String dataId,
            String content,
            String type,
            String casMd5) {
        return publishConfig(AliyunCredentialDomain.TEST, serverAddress, instanceId,
                namespaceId, group, dataId, content, type, casMd5);
    }

    default String deleteConfig(
            String serverAddress,
            String instanceId,
            String namespaceId,
            String group,
            String dataId) {
        return deleteConfig(AliyunCredentialDomain.TEST, serverAddress, instanceId,
                namespaceId, group, dataId);
    }

    default List<NacosConfigHistoryItem> listConfigHistory(
            String serverAddress,
            String instanceId,
            String namespaceId,
            String group,
            String dataId,
            int pageNum,
            int pageSize) {
        return listConfigHistory(AliyunCredentialDomain.TEST, serverAddress, instanceId,
                namespaceId, group, dataId, pageNum, pageSize);
    }

    default String getConfigHistoryContent(
            String serverAddress,
            String instanceId,
            String namespaceId,
            String group,
            String dataId,
            long nid) {
        return getConfigHistoryContent(AliyunCredentialDomain.TEST, serverAddress, instanceId,
                namespaceId, group, dataId, nid);
    }

    default List<NacosConfigListenerItem> listConfigListeners(
            String serverAddress,
            String instanceId,
            String namespaceId,
            String group,
            String dataId) {
        return listConfigListeners(AliyunCredentialDomain.TEST, serverAddress, instanceId,
                namespaceId, group, dataId);
    }
}
