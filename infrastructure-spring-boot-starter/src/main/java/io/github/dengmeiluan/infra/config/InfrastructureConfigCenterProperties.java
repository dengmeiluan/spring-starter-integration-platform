package io.github.dengmeiluan.infra.config;

import lombok.Getter;
import lombok.Setter;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 服务配置中心配置项（{@code infrastructure.config-center.*}）。
 *
 * <p>默认关闭：只有显式 {@code enabled: true} 才装配端点与 MCP 动作——配置中心读的是
 * 任意 Data ID 的原文，与连接中心（解析成连接）风险面不同，不该被顺手打开。
 *
 * <p>{@code scope} 决定命名空间可见范围：
 * <ul>
 *   <li>{@code REGISTERED}（默认）：只暴露 {@link #namespaces} 里登记的命名空间；</li>
 *   <li>{@code ALL}：从 MSE 控制面自动发现全部命名空间——响应必须带 {@code scope=ALL}，
 *       否则「看到的是全集还是子集」无法区分，是本模块最关键的一条语义。</li>
 * </ul>
 */
@Getter
@Setter
public class InfrastructureConfigCenterProperties {

    /** 总开关；默认关闭。 */
    private boolean enabled = false;

    /**
     * 命名空间可见范围。
     *
     * <p>2026-11-13 用户确认改为默认 {@code ALL}：产品要的是「打开就能看见所有命名空间的配置」，
     * 而不是先配一遍登记表。代价是 MSE 上新建的命名空间会自动进入所有人视野——
     * 这是**用户明确接受的风险**，页面侧以常驻横幅把「范围=全部（含未登记）」说清楚。
     * 需要收口时改回 {@code REGISTERED} 即可。
     */
    private ConfigCenterScope scope = ConfigCenterScope.ALL;

    /** {@code scope=REGISTERED} 时生效的登记表。 */
    private List<Namespace> namespaces = new ArrayList<Namespace>();

    /** 可选：限制可见分组；留空表示该命名空间下全部分组可见。 */
    private List<String> groups = new ArrayList<String>();

    /** 单份配置原文的截断阈值（字符数）；超过则截断并在响应里标记 truncated。 */
    private int maxContentChars = 512 * 1024;

    /**
     * 全环境（dev / qa / uat / prod 等所有命名空间）读配置原文、对比、历史原文、搜索与 MCP 资源时，
     * 是否对密钥类键与 URL 内嵌凭据统一脱敏（默认 **false**，仅生产命名空间经
     * {@link #maskProductionSecrets} 默认脱敏）。
     *
     * <p>默认仅对生产命名空间脱敏，{@code qa}/{@code uat} 保持原文可见与正常编辑/发布/回滚/删除；
     * 当部署显式开启 {@code maskAllSecrets = true} 时，任何含脱敏凭据的配置文件在控制台与 MCP 面
     * 均自动进入只读保护（{@code MASKED_CONFIG_WRITE_FORBIDDEN}），防止使用打码占位 {@code ******}
     * 覆盖真实凭据或误删凭据文件；不含密钥的普通非生产配置保持可编辑、可回滚、可删除。
     */
    private boolean maskAllSecrets = false;

    /**
     * 生产命名空间读配置原文时是否对账号/密钥类键脱敏（默认 **true**）。
     *
     * <p>配置中心是「原文、不过滤」的只读视图，但生产配置里有 DB 口令、AK/SK 等凭据；
     * 连接中心/资源中心的纪律是「凭据不随列表与详情外泄」，配置原文不能成为旁路。
     * 需要看真值时应走单独的授权与审计，而不是把开关关掉。
     */
    private boolean maskProductionSecrets = true;

    /**
     * 是否允许向生产命名空间发布配置（默认 **false**，2026-11-21 配置写路径）。
     *
     * <p>读路径 {@link #maskProductionSecrets} 默认打码、写路径默认整体拒发——两者共同
     * 构成「生产配置改不动也看不全」的双闸。要打开生产发布必须显式置 true，并且应
     * 同时意识到：读侧打码开着时，编辑器拿到的 baseMd5 是打码内容的 MD5，与服务端
     * 比对的远端原文 MD5 必然不等 → 发布恒冲突（fail-closed，见 publish 链实现注释）。
     * 想真正可编辑生产，需要连脱敏口径一起评估，而不是只掰这一个开关。
     */
    private boolean allowPublishProduction = false;

    /**
     * 是否允许删除生产命名空间的配置（默认 **false**，2026-11-21 波10 DELETE 链）。
     *
     * <p><b>与 {@link #allowPublishProduction} 刻意分开</b>：发布是覆盖写（误发还能靠
     * Nacos /history 回滚），删除是移除坐标本身（恢复只能去数据面控制台从历史里捞），
     * 两者风险不同级——敢开发布不等于敢开删除。生产默认拒删（fail-closed），
     * {@code PRODUCTION_DELETE_FORBIDDEN} 独立错误码，与本开关同名同义。
     */
    private boolean allowDeleteProduction = false;

    public void setNamespaces(List<Namespace> namespaces) {
        this.namespaces = namespaces == null
                ? new ArrayList<Namespace>()
                : new ArrayList<Namespace>(namespaces);
    }

    public void setGroups(List<String> groups) {
        this.groups = groups == null
                ? new ArrayList<String>()
                : new ArrayList<String>(groups);
    }

    public List<Namespace> getNamespaces() {
        return Collections.unmodifiableList(namespaces);
    }

    public List<String> getGroups() {
        return Collections.unmodifiableList(groups);
    }

    /** 命名空间可见范围。 */
    public enum ConfigCenterScope {
        /** 只暴露登记过的命名空间。 */
        REGISTERED,
        /** 自动发现全部命名空间（响应须标记 scope=ALL）。 */
        ALL
    }

    /** 一条命名空间登记。 */
    @Getter
    @Setter
    public static class Namespace {
        private String namespaceId;
        private String namespaceName;
        private String environment;
    }
}
