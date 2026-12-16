package io.github.dengmeiluan.infra.config;

import io.github.dengmeiluan.infra.security.AliyunCredentialDomain;
import lombok.Data;
import lombok.ToString;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import jakarta.annotation.PostConstruct;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 业务模块属性（连接中心/资源目录）。
 *
 * <p>本类由 worktree config.InfrastructureProperties 改名迁入，与总开关类
 * {@link InfrastructureProperties}（enabled 默认 true + flyway 嵌套）同前缀
 * infrastructure 共存——控制器 R2 裁决锁定为合法形态，不再合并：Spring 宽松绑定
 * 各自取键，infrastructure.enabled 同键双绑恰好联动（开 starter 即开业务），
 * 业务键（cache-seconds 等）只进本类，flyway.* 只进总开关类，互不串扰。
 * 绑定行为由 PropertiesBindingTest 锁定。
 */
@Data
@Component
@ConfigurationProperties(prefix = "infrastructure")
public class InfrastructureModuleProperties {
    private boolean enabled = false;
    private List<String> regions = new ArrayList<>();
    private List<String> instances = new ArrayList<>();
    private List<String> namespaces = new ArrayList<>(Arrays.asList("dev", "qa", "uat"));
    private List<String> groups = new ArrayList<>(Arrays.asList("public"));
    private int cacheSeconds = 300;
    /**
     * 控制台基地址（2026-11-24）：Nacos 配置解析来的资源没有云厂商控制台模板，
     * console-link 用它拼**本控制台**的资源详情深链
     * （{base}/index.html#/resource-locator?resourceKey=…）。空=不提供链接（默认，
     * fail-closed）；宿主按自己的部署域名填 https 基址。
     */
    private String consoleBaseUrl = "";
    private int revealSeconds = 30;
    private int pageSize = 100;
    private int requestTimeoutSeconds = 10;
    private Map<String, NacosDataPlaneInstance> nacosDataPlaneInstances = Collections.emptyMap();
    private ResourceCatalog resourceCatalog = new ResourceCatalog();
    private Export export = new Export();
    private Jobs jobs = new Jobs();
    private Verification verification = new Verification();
    private ConnectionSnapshot connectionSnapshot = new ConnectionSnapshot();
    private Snapshots snapshots = new Snapshots();
    private PlatformLink platformLink = new PlatformLink();
    private InfrastructureConfigCenterProperties configCenter = new InfrastructureConfigCenterProperties();

    public InfrastructureConfigCenterProperties getConfigCenter() {
        return configCenter;
    }

    public void setConfigCenter(InfrastructureConfigCenterProperties configCenter) {
        this.configCenter = configCenter == null
                ? new InfrastructureConfigCenterProperties()
                : configCenter;
    }

    public void setNacosDataPlaneInstances(
            Map<String, NacosDataPlaneInstance> nacosDataPlaneInstances) {
        this.nacosDataPlaneInstances = nacosDataPlaneInstances == null
                ? Collections.emptyMap()
                : Collections.unmodifiableMap(new LinkedHashMap<>(nacosDataPlaneInstances));
    }

    /**
     * ENV-05: every registered data-plane instance must map through
     * {@link AliyunCredentialDomain#forEnvironment} — the single mapping
     * fact — so registration properties can never smuggle a non-canonical
     * environment alias (such as "prd") past the credential domain wall.
     * Runs at startup; a bad registration fails application boot.
     */
    @PostConstruct
    public void validateNacosDataPlaneInstances() {
        for (Map.Entry<String, NacosDataPlaneInstance> entry
                : nacosDataPlaneInstances.entrySet()) {
            AliyunCredentialDomain.forEnvironment(entry.getValue().getEnvironment());
        }
        validateConfigCenter();
    }

    /**
     * 服务配置中心启动期校验：启用了登记制却没登记任何命名空间时——页面会是一片空白，
     * 而空白会被读成「没有配置」。宁可启动失败并把修法写进报文。
     */
    public void validateConfigCenter() {
        if (configCenter == null || !configCenter.isEnabled()) {
            return;
        }
        if (configCenter.getScope() == InfrastructureConfigCenterProperties.ConfigCenterScope.REGISTERED
                && configCenter.getNamespaces().isEmpty()) {
            throw new IllegalStateException(
                    "infrastructure.config-center 已启用但未登记任何命名空间；"
                            + "请配置 namespaces 或将 scope 置为 ALL");
        }
    }

    @Data
    public static class NacosDataPlaneInstance {
        private boolean enabled = false;
        private String environment;
        private String providerType;
        private String regionId;
        private String instanceId;
        private String instanceName;
        private String serverAddress;
        private List<String> namespaceIds = Collections.emptyList();
        private List<String> groups = Collections.emptyList();
        private String namespaceId;
        private String namespaceName;
    }

    @Data
    public static class ConnectionSnapshot {
        private boolean enabled = false;
        private long refreshInitialDelayMillis = 60_000L;
        private long refreshFixedDelayMillis = 3_600_000L;

        public void validate() {
            if (refreshInitialDelayMillis < 10_000L || refreshInitialDelayMillis > 1_800_000L) {
                throw new IllegalArgumentException(
                        "Infrastructure connection snapshot refresh initial delay must be"
                                + " between 10 seconds and 30 minutes");
            }
            if (refreshFixedDelayMillis < 300_000L || refreshFixedDelayMillis > 86_400_000L) {
                throw new IllegalArgumentException(
                        "Infrastructure connection snapshot refresh fixed delay must be"
                                + " between 5 minutes and 24 hours");
            }
        }
    }

    @Data
    public static class Snapshots {
        private int keepLatestSnapshots = 50;
        private int keepStructureVersions = 2;
        private int cleanupBatchSize = 500;

        public void validate() {
            if (keepLatestSnapshots < 1 || keepLatestSnapshots > 1000) {
                throw new IllegalArgumentException(
                        "Infrastructure snapshot retention count must be between 1 and 1000");
            }
            if (keepStructureVersions < 1 || keepStructureVersions > 10) {
                throw new IllegalArgumentException(
                        "Infrastructure structure version retention must be between 1 and 10");
            }
            if (cleanupBatchSize < 1 || cleanupBatchSize > 5000) {
                throw new IllegalArgumentException(
                        "Infrastructure snapshot cleanup batch size must be between 1 and 5000");
            }
        }
    }

    @Data
    public static class Export {
        private int maxRecords = 1000;
        private long maxBytes = 10L * 1024L * 1024L;
    }

    @Data
    public static class Jobs {
        private int maxJobs = 200;
        private int retentionSeconds = 300;
    }

    @Data
    public static class Verification {
        private int maxConcurrency = 2;
        private int connectTimeoutSeconds = 3;
        private int operationTimeoutSeconds = 5;
        private int maxSelectedRecords = 100;
        private Audit audit = new Audit();

        @Data
        public static class Audit {
            private int reuseHours = 24;
            private int retentionDays = 90;
            private int cleanupBatchSize = 500;

            public void validate() {
                if (reuseHours < 1 || reuseHours > 168) {
                    throw new IllegalArgumentException(
                            "Infrastructure verification audit reuse hours must be between 1 and 168");
                }
                if (retentionDays < 1 || retentionDays > 365) {
                    throw new IllegalArgumentException(
                            "Infrastructure verification audit retention days must be between 1 and 365");
                }
                if (cleanupBatchSize < 1 || cleanupBatchSize > 5000) {
                    throw new IllegalArgumentException(
                            "Infrastructure verification audit cleanup batch size must be between 1 and 5000");
                }
            }
        }
    }

    @Data
    public static class ResourceCatalog {
        private boolean enabled = false;
        private boolean productionEnabled = false;
        private List<String> productionProducts =
                Collections.unmodifiableList(new ArrayList<>(Arrays.asList("RDS", "POLARDB")));
        private List<String> productionDeepScanProducts = Collections.emptyList();
        /**
         * 生产只读观测开关。
         *
         * <p><b>starter 默认关闭</b>（公共库不该替宿主决定扫客户生产）；宿主需要「生产也能
         * 定位资源」时显式开启，并把 products 列成只读产品白名单。它只控制**元数据枚举**
         * 是否覆盖生产，与写能力解耦：生产写仍被 MCP 生产护栏 / 资源策略写分支 / 写凭证
         * 不导出三道门挡死。</p>
         *
         * <p>开启后的影响：生产中间件会按 {@code scan-fixed-delay-millis} 周期性收到只读
         * 枚举请求（listTopics/describeGroups/cat/indices/information_schema/nacos list），
         * 深扫产物（topic/消费组/索引/表）会成倍增加投影行数。</p>
         *
         * <p>products <b>空 = 一个都不观测</b>（fail-closed）：开了总开关却忘配名单时宁可
         * 不扫，也不静默扩大生产连接面。</p>
         */
        private boolean productionObservationEnabled = false;
        private List<String> productionObservationProducts = Collections.emptyList();
        private List<String> aliyunRegions = Collections.emptyList();
        private Map<String, AliyunCatalogSourceRegistration> aliyunSources = Collections.emptyMap();
        /**
         * 2026-11-30：腾讯云 OpenAPI 来源登记（TROCKET/CKAFKA/TRABBIT 同一形态：
         * enabled/environment/regionId/productType/instanceIds）。产品用目录产品名
         * （ROCKETMQ/KAFKA/RABBITMQ），由 Provider 映射到云产品（TROCKET/CKAFKA/TRABBIT）。
         */
        private Map<String, AliyunCatalogSourceRegistration> tencentSources = Collections.emptyMap();
        private Map<String, NacosCatalogSourceRegistration> nacosSources = Collections.emptyMap();
        /**
         * 来源合并优先级（source_key → 数字，小者先命中）。
         *
         * <p>2026-11-13：`/sources` 端点的优先级此前只按授权顺序编号；这里给出真实的
         * 配置面——接入方在 yml 里写 `infrastructure.resource-catalog.source-priority.{key}: 10`
         * 即可表达「谁先命中」。未配置的来源回落到授权顺序 ×10，不改变既有行为。
         */
        private Map<String, Integer> sourcePriority = Collections.emptyMap();
        /**
         * 来源级关键字匹配规则（source_key → 规则），**自定义匹配规则的真实配置面**。
         *
         * <p>2026-11-13：此前 `/sources` 端点下发的「匹配字段 / 关键字模式」是**写死的常量**
         * （`SOURCE_KEYWORD_FIELDS` + `contains`），页面上看起来是可配置的规则、实际一份都改不了。
         * 那是最坏的一种「配置面」：看得见、改不动、还不报错。
         *
         * <p>现在每个来源可以声明自己的命中字段与匹配模式；未声明的来源回落到内置默认
         * （四个身份字段 + `contains`），所以既有宿主**零配置行为不变**。
         *
         * <p>字段名会被下推到 SQL（{@code search_text} 之类），因此**必须**在
         * {@link io.github.dengmeiluan.infra.catalog.InfrastructureMatchRuleRegistry#KNOWN_FIELDS}
         * 白名单内——未知字段在启动期直接失败，不静默丢弃（否则接入方以为规则生效了）。
         */
        private Map<String, io.github.dengmeiluan.infra.catalog.InfrastructureSourceMatchRule>
                sourceMatchRules = Collections.emptyMap();
        private int scanFixedDelayMillis = 300_000;
        /**
         * 2026-11-29 2.0.370：单来源扫描墙钟预算（默认 180s，1..600）。
         *
         * <p>原默认 30s 低于本仓已观测到的合法扫描耗时——产线成功扫描 p90/p99：
         * ROCKETMQ 最大 21.7s、MYSQL 最大 17.7s、KAFKA 最大 15.2s，并发下再叠加
         * 大库（POLARDB 4 万表）就翻过 30s 墙，来源被每轮记 SOURCE_TIMEOUT 并进
         * 退避黑洞（qa 多个 MYSQL/POLARDB 来源即此形态）。与
         * {@code scanOperationTimeoutSeconds}（单条 JDBC 查询读超时，120s）分层：
         * 本值是「整轮扫描」上限，必须 ≥ 单查询上限 + 枚举/落库开销。</p>
         */
        private int scanTimeoutSeconds = 180;
        private int perSourceTimeoutSeconds = 5;
        private int maxConcurrentSources = 4;
        private int maxLiveSearchSources = 20;
        private int maxSearchGroups = 1_000_000;
        private int maxResourcesPerSource = 10_000;
        /**
         * 2026-12-01：单源结构枚举表数上限（默认 5000）。
         *
         * <p>生产实测：12,394 / 17,297 表的共享 PolarDB 在 4 路并发扫描时，列/索引指纹
         * （52.8 万个 ColumnSignature + 字符串/Map 节点）直接把 384MB 堆打到 OOM，
         * HTTP 线程随后全部分配失败——「Infra 卡死」的真实根因。表清单本身很轻，
         * 但每张表的列/索引指纹是数量级更重的对象图。</p>
         *
         * <p>超过本上限的源每轮最多收录 N 张表（N = 本值）并按游标轮转，
         * 跳过列/索引枚举并标记 SOURCE_PARTIAL；PARTIAL 不触发存量表失活，
         * 多轮覆盖全部表。小于上限的源行为不变。</p>
         */
        private int scanStructureMaxTables = 2_000;
        /**
         * 2026-12-01：单轮扫描最多派发的来源数（0 = 不限制，默认 0 保持旧行为）。
         *
         * <p>全量 358 个来源串行扫描单轮可跑数小时，长期占用扫描线程和宿主连接。
         * 宿主可设 32–128，把全量拆成多轮；调度器按轮转游标推进，避免总是扫前 N 个。</p>
         */
        private int scanMaxSourcesPerRound = 0;
        /**
         * 2026-12-01：单轮扫描墙钟预算秒数（默认 0 = 不限制）。
         *
         * <p>到预算后不再派发新来源，已在途来源跑完即结束本轮；未派发来源留给下一轮。
         * 与 {@code scanMaxSourcesPerRound} 配合，保证扫描永远是可中断的后台轮次，
         * 不会出现「一跑几小时、期间服务不可用」的形态。</p>
         */
        private int scanRoundBudgetSeconds = 0;
        /**
         * 2026-12-01：批次复用缓存单条最多资源数（默认 2000，0 = 不限制）。
         *
         * <p>批次复用缓存会持有整批 {@code ScannedInfrastructureResource} 20 分钟；
         * 12k/17k 表的大源单条就占数十 MB，多条叠加会持续抬高堆占用。超过上限的
         * 大源不进入批次复用缓存，但扫描状态摘要（digest）仍会跳过无变化的落库。</p>
         */
        private int scanBatchReuseMaxResources = 2_000;
        /**
         * 2026-12-07：批次复用缓存**全部条目合计**最多资源数（默认 10000，0 = 不限制）。
         *
         * <p>生产证据（infra 宿主 Xmx1024m，12-03 → 12-07 反复 Java heap space OOM、
         * 打死 Tomcat NIO Poller 后僵死 4 天）：full GC 后仍有 18,877 个
         * {@code ScannedInfrastructureResource} 被复用缓存钉住（≈400MB）。单条上限
         * {@code scanBatchReuseMaxResources} 管不住「很多条中等批次叠加」，且过期条目
         * 此前只在同源再扫时才移除。超过本预算按缓存时间从旧到新淘汰；ES 扫描器的签名
         * 复用缓存同样按本预算封顶。</p>
         */
        private int scanBatchReuseMaxTotalResources = 10_000;
        /** V4 内存快照行数上限：超出拒载（防逻辑组暴涨压堆）。
         *  2.0.0：memory-search-enabled 开关已移除——投影维护链无条件装配，
         *  本上限仅剩快照加载的堆保护语义（维护链 diff 与批量选择缓存仍在用快照）。 */
        private int memorySearchMaxGroups = 200_000;
        /** V4 扫描治理：失败来源指数退避封顶秒数（5min 起 2 的幂至此封顶）。 */
        private int scanBackoffMaxSeconds = 3600;
        /** V4 扫描治理：单来源扫描时长预算秒数，超出中断记 PARTIAL。 */
        private int scanSourceBudgetSeconds = 600;
        /**
         * 2026-11-29：扫描连接的 **JDBC 读超时** 秒数（默认 120，上限 600）。
         *
         * <p>与 {@code verification.operationTimeoutSeconds}（5s，验证要快）解耦：
         * 生产 POLARDB 40,206 表的 {@code information_schema.statistics} 单查询实测 > 5s，
         * 沿用验证口径会让大库每轮 {@code sqlState=08S01} 断连、降级成缓存指纹
         * （实测日志 {@code full enumeration failed, degrade to cached fingerprints}）。</p>
         */
        private int scanOperationTimeoutSeconds = 120;
        /**
         * 2026-11-24 检索投影存储损坏自愈（默认关）。@ConditionalOnProperty 读本键——
         * 字段必须在此声明，否则绑定不到值、条件恒 false，自愈 bean 永不注册（线上实测
         * 零日志的根因）。开启后探针仅命中 XX000 段文件/断言等存储损坏才 TRUNCATE+重灌。
         */
        private boolean selfHealSearchProjection = false;
        /** 2026-09-14 GC 治理：结构签名未变时跳过列/索引重枚举的 TTL 秒数；<=0 关闭跳过。 */
        private int scanStructureSkipTtlSeconds = 1800;
        /**
         * 2026-11-25：跨源收养的批量阈值，默认 5000。单源资源数超过该值时跳过收养校正——
         * 4 万表库一轮要按族跑数百次百万行 COUNT（load 期 statement timeout、整批 reconcile 失败），
         * 收养只是兜底校正，不值得让大库拖垮整库；小/中源照常。
         */
        private int adoptionMaxBatch = 5000;
        /**
         * 2026-11-26：每次 reconcile 后的强制停顿毫秒（默认 0）。宿主若发现扫描写窗口把
         * 交互读拖到语句超时，可设 1500–3000 把写脉冲摊平；扫描变慢，但读有 IO 余量。
         */
        private int reconcilePauseMillis = 0;
        /**
         * 2026-11-25：全局 reconcile（目录写库）并发闸门，默认 2。
         * 扫描器读中间件可由 max-concurrent-sources 并行，但落库是重写/大事务；
         * 调度派发（4 路）与周期陈旧刷新（1 路）叠加时会把宿主 PG 压到连扫描自身都
         * DataAccessResourceFailure、census 越过 2s。默认 2：读可并行、写有上限。
         */
        private int scanMaxConcurrentReconciles = 2;
        /**
         * 2026-11-25：批次复用 TTL 秒数（每源「多久最多真扫一次」）。>0 覆盖默认值，
         * &lt;=0 沿用 {@link #scanStructureSkipTtlSeconds}（历史行为）。
         * 关键：这是「元数据新鲜度上界」的唯一开关——设为 1800 即保证同一来源
         * （含生产只读观测）最迟 30 分钟内真扫一次；结构枚举仍按
         * scan-structure-skip-ttl-seconds（默认/宿主 7200）跳过，不会因此加重列/索引重读。
         */
        private int scanBatchReuseTtlSeconds = -1;
        /** 2026-11-25：周期「陈旧来源定向刷新」开关（默认关，宿主显式开启）。 */
        private boolean staleRefreshEnabled = false;
        /** 周期陈旧刷新的间隔毫秒（fixedDelay；默认 10 分钟）。 */
        private long staleRefreshFixedDelayMillis = 600_000L;
        /** 周期陈旧刷新首轮延迟毫秒（默认 2 分钟，避开启动高峰）。 */
        private long staleRefreshInitialDelayMillis = 120_000L;
        /** 周期陈旧刷新判定窗口秒数（默认 1800，范围 60–86400）。 */
        private int staleRefreshOlderThanSeconds = 1800;
        /** 周期陈旧刷新单轮最多来源数（默认 5，范围 1–20）。 */
        private int staleRefreshMaxSources = 5;
        /** 2026-09-24 stale 失活批：last_seen_at 早于 N 天的目录行由维护任务置
         *  active=false（源整体下线后无人触发连续缺失失活的机制洞）。<=0 关闭。
         *  失活可自愈：源回归后重扫 upsert ON CONFLICT 刷回 active=true。 */
        private int staleRowDeactivationDays = 14;
        /** stale 失活批调度间隔毫秒（fixedDelay；首轮由 initial-delay 常量错开启动扫描）。 */
        private int staleDeactivationFixedDelayMillis = 21_600_000;
        /**
         * 2026-11-26（登记对账）：一轮发现成功后，退役「本轮未发现」的孤儿登记行
         * （scan_state + source_registry）。孤儿行此前只增不减——源键随 Nacos 更新
         * 变化后页面永远展示 FAILED，且强扫也恢复不了（本轮根本没被尝试）。
         *
         * <p>护栏（缺一不删）：作用域发现状态必须 SUCCESS 且发现集非空、登记行
         * update_time 早于 {@link #sourceRetireAfterSeconds}、且该 source_key 名下
         * 已无任何注册行。/sources 只读本库，不触达任何中间件，生产写底线不受影响。</p>
         */
        private boolean sourceRetireEnabled = true;
        /** 孤儿登记行年龄阈值秒数（默认 6 小时 ≈ 72 个调度轮次；范围 600–604800）。 */
        private int sourceRetireAfterSeconds = 21_600;
        /**
         * 2026-11-27（detail-panels 实时面板的共享短 TTL 缓存，0 = 关闭）。
         *
         * <p>背景：detail-panels 每次请求都真实连中间件（Kafka describe / Redis INFO /
         * ES mapping），生产实测单次 1.2–1.3s。多个 agent 轮询同一资源时会把这个代价
         * 乘以请求数——对中间件是不必要的压力，也让 MCP 面的感知延迟贴着 2s 预算。
         *
         * <p>取值必须**小于** provider 下发的 {@code ttlSeconds}（60s）：那份 TTL 是
         * 「前端多久该刷新」，本缓存是「服务端多久内可直接复用同一次真实读取」。
         * 默认 15s ≈ 1/4 个刷新周期——实时性不变，重复轮询不再重复读中间件。
         * 缓存键含 resourceKey + 认证作用域指纹（不同 key 的可见范围绝不串），
         * 条目只缓存成功结果（异常不缓存，下一次立刻重试）。</p>
         */
        private int detailPanelCacheSeconds = 15;

        public void setProductionProducts(List<String> productionProducts) {
            this.productionProducts = immutableList(productionProducts);
        }

        public void setProductionDeepScanProducts(List<String> productionDeepScanProducts) {
            this.productionDeepScanProducts = immutableList(productionDeepScanProducts);
        }

        public void setProductionObservationProducts(
                List<String> productionObservationProducts) {
            this.productionObservationProducts =
                    immutableList(productionObservationProducts);
        }

        public void setAliyunRegions(List<String> aliyunRegions) {
            this.aliyunRegions = immutableList(aliyunRegions);
        }

        public void setAliyunSources(Map<String, AliyunCatalogSourceRegistration> aliyunSources) {
            this.aliyunSources = immutableMap(aliyunSources);
        }

        public Map<String, AliyunCatalogSourceRegistration> getTencentSources() {
            return tencentSources;
        }

        public void setTencentSources(
                Map<String, AliyunCatalogSourceRegistration> tencentSources) {
            this.tencentSources = immutableMap(tencentSources);
        }

        public void setNacosSources(Map<String, NacosCatalogSourceRegistration> nacosSources) {
            this.nacosSources = immutableMap(nacosSources);
        }

        public void setSourceMatchRules(Map<String,
                io.github.dengmeiluan.infra.catalog.InfrastructureSourceMatchRule> sourceMatchRules) {
            this.sourceMatchRules = immutableMap(sourceMatchRules);
        }

        public void setSourcePriority(Map<String, Integer> sourcePriority) {
            this.sourcePriority = immutableMap(sourcePriority);
        }

        private static List<String> immutableList(List<String> values) {
            return values == null
                    ? Collections.emptyList()
                    : Collections.unmodifiableList(new ArrayList<>(values));
        }

        private static <T> Map<String, T> immutableMap(Map<String, T> values) {
            return values == null
                    ? Collections.emptyMap()
                    : Collections.unmodifiableMap(new LinkedHashMap<>(values));
        }
    }

    @Data
    public static class PlatformLink {
        /** AES-GCM 密钥材料（宿主 yml infrastructure.platform-link.secret-key 注入）。 */
        @ToString.Exclude
        private String secretKey;
        /** reveal 明文前端展示 TTL 秒数。 */
        private int revealSeconds = 30;
    }

}