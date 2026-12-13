package io.github.dengmeiluan.infra.configcenter;

import io.github.dengmeiluan.infra.catalog.InfrastructureConfigCenterException;
import io.github.dengmeiluan.infra.common.PageResult;
import io.github.dengmeiluan.infra.core.InfrastructureCancelContext;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigContentVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigEntryVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigNamespaceVO;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Callable;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/**
 * 配置内容全文搜索的唯一实现（2026-11-20：从 MCP invoker 下沉到服务层，REST 与 MCP 共用）。
 *
 * <p><b>为什么是「以服务接口为参数的静态编排」而不是 Default 实现里的私有方法</b>：
 * 搜索的取数原语就是服务自身的 {@code listNamespaces / listConfigs / getConfig}
 * （可见命名空间、group 白名单、生产脱敏、截断——全部守卫同链复用，零旁路）。
 * 编排放在接口 default 方法背后的这个静态类里，REST（走 {@code service.searchContent}）
 * 与 MCP invoker（直接调本类、把服务实例传进来）走的是**同一份字节**——不是两份实现。
 * invoker 不经接口方法转一手的原因：Mockito 的 mock 会拦下 default 方法并返回 null，
 * 测试替身只桩了 listConfigs/getConfig 这些原语（见 McpFaceHardeningTest），经接口转手
 * 会让整条链在测试里变成 null；直接传入服务实例则原语桩照常生效，行为锁全部保留。
 *
 * <p><b>语义（自 MCP 落地起逐字保留，前端契约同名对齐）</b>：
 * <ul>
 *   <li>keyword 子串匹配，大小写不敏感（Locale.ROOT）——搜密码/域名场景漏报比误报危险
 *       （漏一份=该改的文件没改到），宽松方向的代价只是多看一眼；</li>
 *   <li>命中回坐标 + 第一个命中行号 + 行内前后 {@value #SNIPPET_CHARS} 字符片段（字符而非
 *       字节：中文配置不被劈成乱码）；要全文用 get-config；</li>
 *   <li>疑似密钥行（判定见 {@link #secretKeyLine}：key 名**或整行**含标记词即连坐）只回
 *       坐标不回片段——片段会流进模型上下文与审计日志，明文密码带出不可逆；</li>
 *   <li>扫描上限 {@value #SCAN_LIMIT} 份（逐份拉原文是重扫）：候选超限只扫前 500 份并
 *       如实 {@code scanLimited=true}（total 不是全集口径），引导加 namespaceId/group 收窄；</li>
 *   <li>单份读取失败只计 {@code errors}（dataId+短码）跳过，绝不连坐其余命中；</li>
 *   <li>候选命名空间来自 listNamespaces 的可见集；listConfigs 抛
 *       NAMESPACE_NOT_VISIBLE（权限中途被收的竞态）不吞——调用方看见明确错误优于
 *       静默缺一个命名空间的搜索结果。</li>
 * </ul>
 */
public final class ConfigContentSearcher {

    /** 目录分页页大小：与服务端 list-configs 的单页上限同款（200）。 */
    static final int CATALOG_PAGE_SIZE = 200;
    /** 目录分页页数护栏：打满即停（远超任何真实命名空间，只为防 total 异常时失控）。 */
    static final int CATALOG_MAX_PAGES = 10;
    /**
     * 单次调用的扫描份数上限（性能护栏：逐份 getConfig 是数据面调用，500 份已是一次重扫）。
     * 公开：MCP 面的截断提示文案要引用同一数值，两处各写一个 500 会漂移。
     */
    public static final int SCAN_LIMIT = 500;
    /** 命中片段的行内前后字符数（字符而非字节：中文配置不被劈成乱码）。 */
    static final int SNIPPET_CHARS = 40;
    /** 内容扫描并发度：逐份 getConfig 是 HTTP 往返，4 路足以把 500 份从分钟级压到秒级。 */
    static final int SCAN_CONCURRENCY = 4;
    /**
     * 单次搜索的总预算：2026-11-23 用户硬指标「MCP 一个接口 2 秒内必须友好返回」——
     * 到点取消未完成任务并如实标 scanLimited/TIMEOUT，绝不无限占线程。
     */
    static final long SCAN_BUDGET_MS = 2_000L;

    /** Daemon 线程池：进程退出不被扫描线程拖住；池大小固定，避免每次调用建池。 */
    private static final ExecutorService SCAN_POOL = Executors.newFixedThreadPool(
            SCAN_CONCURRENCY, (runnable) -> {
                Thread thread = new Thread(runnable, "infra-config-content-scan");
                thread.setDaemon(true);
                return thread;
            });

    /**
     * 疑似密钥行判定（刻意从简）：取行内第一个 = 或 : 之前的文本作 key 名（无分隔符的
     * 行用整行——保守方向：整行含 password 字样也脱敏），小写化后包含
     * password/secret/token/tokenKey/apiKey 任一（不区分大小写）即视为密钥行；
     * **整行**也要过一遍标记词——jdbc url 内嵌 {@code ?password=xxx} 的行 key 名（url）
     * 不含标记，40 字符片段窗口随之把凭据带进模型上下文与审计日志，不可逆；宁可整行连坐
     * （误脱敏的代价只是调用方多点一次 get-config 确认）。
     * 为什么不沿用 {@code ConfigSecretMasker} 的正则：那套是**生产打码值**的规则
     * （access-key、引号形态等），此处要回答的是「片段会不会带出明文密钥」——关键词
     * 包含是最保守也最可解释的形态。tokenKey 已被 token 包含、仍显式列出，
     * 防将来有人收紧 token 判定时漏掉 apiKey 类。
     * 2026-11-21 兵蚁审查补洞：marker 集与 {@code ConfigSecretMasker.SECRET_KEY} 的
     * 词汇面**并轨**——passwd/pwd/access[-_.]key/credential/authorization/private[-_.]key
     * 这些行原先两头都不认（key 名不含旧 marker、值是明文），是 G1「受限口径视一切
     * 命名空间按生产纪律」在片段出口的漏网（见 McpFaceHardeningTest 的 scope 用例）。
     * 连字符/下划线形态必须逐字列出：子串包含判定不认识 accesskey==access-key。
     */
    private static final List<String> SECRET_KEY_MARKERS = Collections.unmodifiableList(
            Arrays.asList("password", "passwd", "pwd", "secret", "token", "tokenkey",
                    "apikey", "api-key", "api_key", "accesskey", "access-key", "access_key",
                    "credential", "credentials", "authorization", "privatekey",
                    "private-key", "private_key"));

    private ConfigContentSearcher() {
    }

    /**
     * 执行搜索。keyword 空白抛 {@link IllegalArgumentException}（各调用面在进本方法前
     * 已按自己的协议给出更准确的报错——MCP -32602 / REST 400；这里是防御性兜底）。
     * 公开静态：MCP invoker 直接调本方法把服务实例传入（不经接口 default 方法转手，
     * 原因见类注释），REST 走接口的 {@code searchContent} default 方法——两路同一份字节。
     */
    public static ConfigContentSearchResult search(
            InfrastructureConfigCenterService service,
            String keyword, String namespaceId, String group) {
        if (keyword == null || keyword.trim().isEmpty()) {
            throw new IllegalArgumentException("keyword 必填（配置原文的子串匹配关键词）");
        }
        InfrastructureCancelContext.checkCancelled();
        String needle = keyword.trim();
        String loweredNeedle = needle.toLowerCase(Locale.ROOT);
        List<String> namespaces = new ArrayList<String>();
        if (namespaceId != null && !namespaceId.isEmpty()) {
            namespaces.add(namespaceId);
        } else {
            List<InfrastructureConfigNamespaceVO> visible = service.listNamespaces();
            if (visible != null) {
                for (InfrastructureConfigNamespaceVO ns : visible) {
                    if (ns != null && ns.getNamespaceId() != null) {
                        namespaces.add(ns.getNamespaceId());
                    }
                }
            }
        }

        long startedAt = System.currentTimeMillis();
        boolean scanLimited = false;
        List<ConfigContentSearchResult.Match> matches =
                new ArrayList<ConfigContentSearchResult.Match>();
        List<ConfigContentSearchResult.SearchError> errors =
                new ArrayList<ConfigContentSearchResult.SearchError>();
        List<Callable<ScanOutcome>> tasks = new ArrayList<Callable<ScanOutcome>>();
        List<InfrastructureConfigEntryVO> taskEntries = new ArrayList<InfrastructureConfigEntryVO>();
        for (String ns : namespaces) {
            InfrastructureCancelContext.checkCancelled();
            for (InfrastructureConfigEntryVO entry : catalogOf(service, ns, group)) {
                InfrastructureCancelContext.checkCancelled();
                if (tasks.size() >= SCAN_LIMIT) {
                    // 候选超出扫描上限：只扫前 500 份，剩余的如实标注（scanLimited）引导收窄
                    scanLimited = true;
                    break;
                }
                final String taskNamespace = ns;
                taskEntries.add(entry);
                tasks.add(InfrastructureCancelContext.wrapCallable(
                        () -> fetchAndMatch(service, taskNamespace, entry, needle, loweredNeedle)));
            }
            if (scanLimited) {
                break;
            }
        }
        InfrastructureCancelContext.checkCancelled();
        long remainingMs = InfrastructureCancelContext.remainingMillis();
        long effectiveBudgetMs = Math.min(SCAN_BUDGET_MS, Math.max(1L, remainingMs));
        // 2026-11-23 全栈审计 P1：逐份串行 getConfig 会持线程数分钟（500 份 × 每份一次
        // 数据面往返）。改为固定 4 路并发 + 2s 总预算；invokeAll 保序，命中/错误仍按
        // 扫描序落盘，语义与串行版逐字一致。超预算的份如实记 TIMEOUT 并标 scanLimited。
        List<Future<ScanOutcome>> futures;
        try {
            futures = SCAN_POOL.invokeAll(tasks, effectiveBudgetMs, TimeUnit.MILLISECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            InfrastructureCancelContext.checkCancelled();
            throw new IllegalStateException("配置内容检索被中断", ex);
        }
        for (int i = 0; i < futures.size(); i++) {
            if (InfrastructureCancelContext.isCancelled()) {
                for (int j = i; j < futures.size(); j++) {
                    futures.get(j).cancel(true);
                }
                InfrastructureCancelContext.checkCancelled();
            }
            Future<ScanOutcome> future = futures.get(i);
            InfrastructureConfigEntryVO entry = taskEntries.get(i);
            if (future.isCancelled()) {
                errors.add(new ConfigContentSearchResult.SearchError(entry.getDataId(), "TIMEOUT"));
                scanLimited = true;
                continue;
            }
            ScanOutcome outcome;
            try {
                outcome = future.get();
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                InfrastructureCancelContext.checkCancelled();
                throw new IllegalStateException("配置内容检索被中断", ex);
            } catch (java.util.concurrent.ExecutionException ex) {
                if (ex.getCause() instanceof CancellationException) {
                    throw (CancellationException) ex.getCause();
                }
                errors.add(new ConfigContentSearchResult.SearchError(entry.getDataId(), "INTERNAL"));
                continue;
            }
            if (outcome.errorCode != null) {
                errors.add(new ConfigContentSearchResult.SearchError(entry.getDataId(), outcome.errorCode));
            } else if (outcome.match != null) {
                matches.add(outcome.match);
            }
        }
        return new ConfigContentSearchResult(tasks.size(), matches, scanLimited, errors,
                System.currentTimeMillis() - startedAt);
    }

    /** 单份配置的扫描结果：命中或错误二选一（成功但未命中两者皆 null）。 */
    private static final class ScanOutcome {
        private final ConfigContentSearchResult.Match match;
        private final String errorCode;

        private ScanOutcome(ConfigContentSearchResult.Match match, String errorCode) {
            this.match = match;
            this.errorCode = errorCode;
        }
    }

    /** 并发扫描的单份任务：取原文 + 匹配；单份失败只回短码，不连坐其余。 */
    private static ScanOutcome fetchAndMatch(
            InfrastructureConfigCenterService service, String namespaceId,
            InfrastructureConfigEntryVO entry, String needle, String loweredNeedle) {
        InfrastructureCancelContext.checkCancelled();
        InfrastructureConfigContentVO vo;
        try {
            vo = service.getConfig(namespaceId, entry.getGroup(), entry.getDataId());
        } catch (CancellationException cancelled) {
            throw cancelled;
        } catch (InfrastructureConfigCenterException ex) {
            return new ScanOutcome(null, ex.getCode());
        } catch (RuntimeException ex) {
            if (InfrastructureCancelContext.isCancelled()) {
                InfrastructureCancelContext.checkCancelled();
            }
            return new ScanOutcome(null, "INTERNAL");
        }
        return new ScanOutcome(matchOf(namespaceId, entry, vo, needle, loweredNeedle), null);
    }

    /**
     * 某命名空间（+可选分组）下的 Data ID 目录，分页 ×200 全量拉（只取第一页会像
     * 「prd 443 条只见 200 条」那样把一半候选静默吞掉）；页数护栏打满即停。
     */
    private static List<InfrastructureConfigEntryVO> catalogOf(
            InfrastructureConfigCenterService service, String namespaceId, String group) {
        List<InfrastructureConfigEntryVO> entries = new ArrayList<InfrastructureConfigEntryVO>();
        int pageNum = 1;
        while (true) {
            InfrastructureCancelContext.checkCancelled();
            PageResult<InfrastructureConfigEntryVO> page = service.listConfigs(
                    namespaceId, group, null, pageNum, CATALOG_PAGE_SIZE);
            List<InfrastructureConfigEntryVO> records = page == null ? null : page.getRecords();
            if (records == null || records.isEmpty()) {
                return entries;
            }
            for (InfrastructureConfigEntryVO entry : records) {
                if (entry != null && entry.getDataId() != null) {
                    entries.add(entry);
                }
            }
            if (records.size() < CATALOG_PAGE_SIZE || pageNum >= CATALOG_MAX_PAGES) {
                return entries;
            }
            pageNum++;
        }
    }

    /**
     * 在（可能已被服务端截断的）返回原文里找 keyword 的第一个命中行，构造命中记录；
     * 未命中返回 null。密钥行只报坐标（secretLine=true、无 preview）。
     */
    private static ConfigContentSearchResult.Match matchOf(
            String namespaceId, InfrastructureConfigEntryVO entry,
            InfrastructureConfigContentVO vo, String needle, String loweredNeedle) {
        if (vo == null || vo.getContent() == null) {
            return null;
        }
        String[] lines = vo.getContent().split("\r?\n", -1);
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            int index = line == null ? -1 : line.toLowerCase(Locale.ROOT).indexOf(loweredNeedle);
            if (index < 0) {
                continue;
            }
            boolean secret = secretKeyLine(line);
            return new ConfigContentSearchResult.Match(
                    namespaceId, entry.getGroup(), entry.getDataId(), i + 1,
                    secret ? null : line.substring(
                            Math.max(0, index - SNIPPET_CHARS),
                            Math.min(line.length(), index + needle.length() + SNIPPET_CHARS)),
                    secret, vo.isMasked());
        }
        return null;
    }

    private static boolean secretKeyLine(String line) {
        if (line == null) {
            return false;
        }
        String key = line;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (c == '=' || c == ':') {
                key = line.substring(0, i);
                break;
            }
        }
        String loweredKey = key.toLowerCase(Locale.ROOT);
        String loweredLine = line.toLowerCase(Locale.ROOT);
        for (String marker : SECRET_KEY_MARKERS) {
            if (loweredKey.contains(marker) || loweredLine.contains(marker)) {
                return true;
            }
        }
        return false;
    }
}
