package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.catalog.InfrastructureConfigCenterErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureConfigCenterException;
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
     * 灰度（beta）发布语义（2026-11-22 betaIps 全链）：{@link #publishConfig} 的灰度重载
     * ——表单体与正式发布<b>完全同一份</b>（dataId/group/tenant/content/type/casMd5），
     * 唯一差别是额外携带 <b>HTTP 请求头 {@code betaIps}</b>（逗号分隔的 IPv4 列表）。
     *
     * <p><b>传法依据（Nacos v1 源码实核，1.4.8 / 2.0.4 同款）</b>：v1
     * {@code ConfigController#publishConfig} 用 {@code request.getHeader("betaIps")} 取值
     * ——betaIps 是**请求头**不是表单参数（官方 OpenAPI 文档未收录它；官方控制台 bundle
     * 实核同款：beta 发布时把 {@code betaIps} 塞进 headers）。写错成表单参数时数据面读到
     * null，会**静默退化成正式全量发布**——那正是灰度最怕的事故形态，所以本重载对
     * 非空白 betaIps 的实现必须走头通道。
     *
     * <p><b>beta 生命周期（v1 源码语义，实现所依赖）</b>：
     * <ul>
     *   <li>betaIps 头非空 → 走 {@code insertOrUpdateBeta}：内容落 beta 侧（upsert——再次
     *       beta 发布会覆盖 beta 内容并更新 IP 列表），<b>正式内容不动</b>；tag 参数在该
     *       分支被忽略（本客户端不发 tag，不受影响）；</li>
     *   <li><b>正式读不受影响</b>：beta 存在时，普通 GET / 长轮询按<b>请求方 IP 是否在
     *       betaIps 内</b>分流——在列表内的客户端读到 beta 内容（响应头 isBeta=true），
     *       其余客户端（含本 starter 的服务端读 {@code readConfig}——出网 IP 不在灰度
     *       列表内）读到的仍是<b>正式（旧）内容</b>。因此 service 层 CAS 前置（重读远端
     *       原文与 baseMd5 比对）在 beta 发布下比对的是<b>正式内容</b>，语义不变；</li>
     *   <li><b>普通发布不清除 beta</b>：不带 betaIps 头的发布只写正式内容，已存在的
     *       beta 继续对灰度 IP 生效——「beta 转 正式」须先数据面 stopBeta
     *       （{@code DELETE /nacos/v1/cs/configs?beta=true}）。这是 v1 协议事实，本链
     *       不在 starter 内封装 stopBeta（能力探测与守卫语义另行立项），javadoc 如实
     *       记录以防误判「发正式=灰度自动结束」；</li>
     *   <li><b>casMd5 在 beta 分支的行为不确定</b>：v1 源码的 beta 分支早于 casMd5 参数
     *       引入、两者无交叉用例；数据面若在 beta 分支忽略 casMd5，防覆盖语义由 service
     *       层本地比对（对正式内容）继续承担；若数据面校验它，比对对象（正式 or beta
     *       内容）亦无文档承诺。本链<b>不依赖</b>数据面侧 CAS 在 beta 下做任何事，
     *       casMd5 照常携带（与正式发布同一份表单体），以数据面实测行为为准。</li>
     * </ul>
     *
     * <p><b>betaIps 形态契约</b>：IPv4 点分十进制（4 段、每段 0-255、无前导空白），
     * 逗号分隔、非空条目，上限 20 条（超限 fail-closed 拒发而不是静默截断）。实现侧
     * 与 service 层双重校验（纵深：REST/MCP 入口先拦，数据面客户端兜底）。
     *
     * <p><b>default 方法的裁决</b>：betaIps 空白（null/全空白）→ 等价正式发布，直接委托
     * 9 参旧签名（既有实现与测试替身零破坏）；非空白 → 默认实现 fail-closed 抛
     * {@code PUBLISH_REJECTED}（本接口的 HTTP 形态只有 Default 实现知道——宿主自替实现
     * 未覆写时<b>绝不</b>退化成「丢掉 betaIps 正式全量发」）。
     *
     * @param betaIps 灰度 IP 列表（逗号分隔）；null/空白 = 正式发布（委托 9 参形态）
     */
    default String publishConfig(
            AliyunCredentialDomain domain,
            String serverAddress,
            String instanceId,
            String namespaceId,
            String group,
            String dataId,
            String content,
            String type,
            String casMd5,
            String betaIps) {
        if (betaIps == null || betaIps.trim().isEmpty()) {
            return publishConfig(domain, serverAddress, instanceId, namespaceId, group,
                    dataId, content, type, casMd5);
        }
        // fail-closed：要灰度却发了全量 = 事故方向（见 javadoc「default 方法的裁决」）
        throw new InfrastructureConfigCenterException(
                InfrastructureConfigCenterErrorCode.PUBLISH_REJECTED);
    }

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
