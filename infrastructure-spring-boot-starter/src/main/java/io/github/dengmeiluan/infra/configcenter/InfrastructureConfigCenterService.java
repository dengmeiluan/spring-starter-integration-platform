package io.github.dengmeiluan.infra.configcenter;

import io.github.dengmeiluan.infra.catalog.InfrastructureAccessScope;
import io.github.dengmeiluan.infra.common.BizException;
import io.github.dengmeiluan.infra.common.PageResult;
import io.github.dengmeiluan.infra.dto.InfrastructureConfigDeleteRequest;
import io.github.dengmeiluan.infra.dto.InfrastructureConfigPublishRequest;
import io.github.dengmeiluan.infra.dto.InfrastructureConfigRollbackRequest;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigContentVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigDiffVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigHistoryDiffVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigGroupVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigEntryVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigHistoryContentVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigHistoryVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigNamespaceVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigReferencingResourcesVO;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 服务配置中心：按 命名空间 → 分组 → Data ID 浏览配置文件并读取原文。
 *
 * <p><b>与连接中心的分工</b>：连接中心把配置**解析**成可用的连接（解析不了的不进列表），
 * 本服务**直通原文**——任何 Data ID 都必须能看。这是两者不能合并的根本原因：
 * 连接中心的降级策略（解析失败即丢弃）对本服务是数据丢失。
 *
 * <p><b>三个失败必须可区分</b>（见 {@code InfrastructureConfigCenterErrorCode}）：
 * 命名空间不可见、数据面超时、配置不存在。任何一个被渲染成空列表都是事故——用户会把
 * 「没拿到」读成「没有」。
 */
public interface InfrastructureConfigCenterService {

    /** 可见命名空间列表；响应带 scope 标记（REGISTERED / ALL）。 */
    List<InfrastructureConfigNamespaceVO> listNamespaces();

    /**
     * 可见命名空间的配置条数（2026-11-23 v3.2）。
     *
     * <p>为什么要批量端点：前端此前为每个 {@code configCount < 0} 的命名空间各发一次
     * {@code /configs?pageSize=1}（N 个命名空间 = N 个 HTTP + N 次数据面往返）。本方法
     * 在服务端用固定 4 路并发取每空间的真实 total，**总预算 800ms**；超时/失败项如实
     * 回 {@code -1}（未知，不是 0）。成功结果缓存 60s，避免翻页/重进页面重复打数据面。
     *
     * @return namespaceId → 可见配置条数；不可得为 -1
     */
    Map<String, Integer> configCounts();

    /**
     * 带缓存口径的条数读取（2026-11-24）：{@code bypassCache=true} 跳过 60s 结果缓存，
     * 供页面「刷新」按钮使用——刷新必须能看到数据面此刻的真实条数，而不是最多 60s
     * 前的缓存。默认实现忽略该参数，保持旧实现兼容。
     */
    default Map<String, Integer> configCounts(boolean bypassCache) {
        return configCounts();
    }

    /**
     * 某命名空间下的配置文件分页。
     *
     * @param namespaceId 必须属于可见集合，否则抛 {@code NAMESPACE_NOT_VISIBLE}
     * @param group       可空；为空表示不按分组过滤
     * @param keyword     可空；Data ID 子串匹配
     */
    PageResult<InfrastructureConfigEntryVO> listConfigs(
            String namespaceId, String group, String keyword, int pageNum, int pageSize);

    /** 单份配置原文；超过阈值时截断并置 {@code truncated}。 */
    InfrastructureConfigContentVO getConfig(String namespaceId, String group, String dataId);

    /**
     * 跨环境对比两份配置。
     *
     * <p>{@code rightDataId} 为空时按 {@code leftDataId} 自动配对：先严格同名，再按
     * 「去掉环境前缀/后缀后同名」匹配；仍配不上则返回 {@code paired=false}——
     * 调用方必须把它呈现成「未配对」，不得当成「无差异」。
     *
     * @param rightDataId 显式指定右侧 Data ID（手动纠正配对用）；为空则自动配对
     */
    InfrastructureConfigDiffVO diffConfig(
            String leftNamespaceId, String leftGroup, String leftDataId,
            String rightNamespaceId, String rightGroup, String rightDataId);

    /**
     * 跨环境对比两份配置，带「不算差异」开关（2026-11-21 R149）：
     * {@code ignoreWhitespace} 归一行首尾空白（含 \t）、{@code ignoreComments} 豁免
     * 行首 # 或 // 注释行——排障时过滤注释/缩进漂移，只看真实键值差异。两开关缺省
     * false，语义边界（开关只影响判定、输出仍带原文、被消解行按 unchanged 处理）见
     * {@link ConfigDiffEngine#diff(String, String, boolean, boolean)}。
     *
     * <p><b>为什么是 default 委托</b>：开关是新增口径，测试替身与既有实现不覆写时
     * 自动保持旧语义（开关被忽略），Default 实现覆写本方法提供真行为——既有调用点
     * 与 mock stub 零被迫改动。</p>
     */
    default InfrastructureConfigDiffVO diffConfig(
            String leftNamespaceId, String leftGroup, String leftDataId,
            String rightNamespaceId, String rightGroup, String rightDataId,
            boolean ignoreWhitespace, boolean ignoreComments) {
        return diffConfig(leftNamespaceId, leftGroup, leftDataId,
                rightNamespaceId, rightGroup, rightDataId);
    }

    /**
     * 跨命名空间的「分组索引」检索（服务端缓存，默认 60s 刷新）。
     *
     * <p>为什么要这个端点：前端做跨命名空间按 group 检索时只能全量拉配置再过滤
     * （qa/uat/prd 合计约 1351 条），既是流量放大，也让换关键字每次都重拉。
     * 服务端缓存索引后，关键字检索在内存完成。
     *
     * <p>为什么不走 Nacos 通配：实测 {@code group=*kw*} 在 MSE 上直接 504 网关超时，
     * {@code group=kw} 又是精确匹配——索引是唯一不依赖通配的可行路径。
     *
     * @param keyword 可空；为空返回全部分组
     */
    List<InfrastructureConfigGroupVO> listGroups(String keyword);

    /**
     * 带缓存口径的分组索引读取（2026-11-24）：{@code bypassCache=true} 强制重建索引，
     * 供页面「刷新」按钮使用。默认实现忽略该参数，保持旧实现兼容。
     */
    default List<InfrastructureConfigGroupVO> listGroups(String keyword, boolean bypassCache) {
        return listGroups(keyword);
    }

    /**
     * 某份配置的变更历史（版本记录列表，不含原文）。
     *
     * <p><b>数据面能力探测</b>：数据面不支持历史查询时抛
     * {@code InfrastructureConfigCenterException(HISTORY_NOT_AVAILABLE)}——调用方必须
     * 如实呈现「该数据面不支持历史查询」，不得 catch 成空列表伪造「没有历史」。
     *
     * @param group 可空；为空按 public 分组（与 {@link #getConfig} 同口径）
     */
    InfrastructureConfigHistoryVO listHistory(
            String namespaceId, String group, String dataId, int pageNum, int pageSize);

    /**
     * 某个历史版本的配置原文（{@code nid} 来自 {@link #listHistory} 的记录）。
     *
     * <p>脱敏纪律与 {@link #getConfig} 同一条链：生产命名空间默认打码
     * （{@code masked=true} 如实标记）。不可用语义同 {@link #listHistory}。
     */
    InfrastructureConfigHistoryContentVO getHistoryContent(
            String namespaceId, String group, String dataId, long nid);

    /**
     * 任意两个历史版本互 diff（2026-11-22 回滚安全链最后一块）：回滚前先看清
     * 「滚回去会改什么」——from/to 两版都是 {@link #listHistory} 记录里的 nid；
     * 任一侧可传哨兵 {@value #NID_CURRENT} 表示<b>当前版</b>（回滚安全链的主形态：
     * diff(current, 目标 nid) = 这次回滚会改掉的全部内容）。
     *
     * <p><b>脱敏取舍（定案）</b>：两侧取数走 {@link #getHistoryContent}（历史版）与
     * {@link #getConfig}（current 侧）的**同一条读链**——可见命名空间 / 组白名单 /
     * 生产脱敏 / 超长截断全部同链复用、零旁路；比对发生在「两侧同链脱敏后的内容」上。
     * 代价如实标注：两版都改过口令时 {@code ******} 对 {@code ******} 会被判 SAME，
     * 真实差异被掩盖——{@code masked=true} 时 VO 的 {@code honestNote} 非空说明这条
     * 边界，<b>不得伪造</b>成「没有差异」。历史不可用语义同 {@link #listHistory}
     * （HISTORY_NOT_AVAILABLE 原样上抛）；非法 nid（非正整数且非哨兵）按参数错 400。
     *
     * <p><b>为什么是 default 方法</b>：取数原语就是本接口自身的
     * {@code getHistoryContent / getConfig}，diff 引擎复用 {@link ConfigDiffEngine}
     * （既有 diffConfig 的行级算法，同类同包）——编排没有第二个实现点，default 直接
     * 落在接口上（判例同 {@link #searchContent}），Default 实现与测试替身自动获得
     * 同一份行为。
     *
     * @param fromNid 数字串（{@link #listHistory} 的 nid）或 {@value #NID_CURRENT}
     * @param toNid   同上；from 侧 = diff 的 left，to 侧 = right
     */
    default InfrastructureConfigHistoryDiffVO diffHistory(
            String namespaceId, String group, String dataId, String fromNid, String toNid) {
        String from = normalizeHistoryNid("fromNid", fromNid);
        String to = normalizeHistoryNid("toNid", toNid);
        String resolvedGroup = group == null || group.trim().isEmpty() ? null : group;
        Side left = "current".equals(from)
                ? Side.of(getConfig(namespaceId, resolvedGroup, dataId))
                : Side.of(getHistoryContent(namespaceId, resolvedGroup, dataId, Long.parseLong(from)));
        Side right = "current".equals(to)
                ? Side.of(getConfig(namespaceId, resolvedGroup, dataId))
                : Side.of(getHistoryContent(namespaceId, resolvedGroup, dataId, Long.parseLong(to)));

        List<ConfigDiffEngine.DiffLine> raw = ConfigDiffEngine.diff(left.content, right.content);
        ConfigDiffEngine.Summary summary = ConfigDiffEngine.summarize(raw);
        List<InfrastructureConfigDiffVO.DiffLineVO> lines =
                new ArrayList<InfrastructureConfigDiffVO.DiffLineVO>();
        for (ConfigDiffEngine.DiffLine line : raw) {
            lines.add(InfrastructureConfigDiffVO.DiffLineVO.builder()
                    .kind(line.kind.name())
                    .leftNumber(line.leftNumber)
                    .rightNumber(line.rightNumber)
                    .left(line.left)
                    .right(line.right)
                    .build());
        }
        boolean masked = left.masked || right.masked;
        return InfrastructureConfigHistoryDiffVO.builder()
                .namespaceId(left.namespaceId != null ? left.namespaceId : right.namespaceId)
                .group(left.group != null ? left.group : right.group)
                .dataId(dataId)
                .fromNid(from)
                .toNid(to)
                .fromMd5(DefaultInfrastructureConfigCenterService.md5Hex(left.content))
                .toMd5(DefaultInfrastructureConfigCenterService.md5Hex(right.content))
                .fromSizeBytes(left.content.length())
                .toSizeBytes(right.content.length())
                .addedLines(summary.added)
                .removedLines(summary.removed)
                .changedLines(summary.changed)
                .identical(summary.identical())
                .truncated(left.truncated || right.truncated)
                .masked(masked)
                .honestNote(masked
                        ? "生产命名空间已脱敏：密钥行两侧都可能是 ******，真实差异可能被掩盖"
                                + "（如两版口令不同但都显示打码）；identical 与 md5 仅对打码后内容成立"
                        : null)
                .lines(lines)
                .build();
    }

    /** {@code current} 哨兵（2026-11-22）：形态对齐写侧 {@code BASE_MD5_CREATE}——字面量、trim 后精确相等。 */
    String NID_CURRENT = "current";

    /** diffHistory 的一侧取数结果（current 侧与历史侧两个 VO 的公共投影）。 */
    final class Side {
        final String namespaceId;
        final String group;
        final String content;
        final boolean truncated;
        final boolean masked;

        private Side(String namespaceId, String group, String content,
                     boolean truncated, boolean masked) {
            this.namespaceId = namespaceId;
            this.group = group;
            this.content = content;
            this.truncated = truncated;
            this.masked = masked;
        }

        static Side of(InfrastructureConfigContentVO vo) {
            return new Side(vo.getNamespaceId(), vo.getGroup(), vo.getContent(),
                    vo.isTruncated(), vo.isMasked());
        }

        static Side of(InfrastructureConfigHistoryContentVO vo) {
            return new Side(vo.getNamespaceId(), vo.getGroup(), vo.getContent(),
                    vo.isTruncated(), vo.isMasked());
        }
    }

    /** nid 参数归一：trim；"current" 哨兵原样返回；否则必须是正整数（BizException=400）。 */
    static String normalizeHistoryNid(String name, String nid) {
        String trimmed = nid == null ? "" : nid.trim();
        if ("current".equals(trimmed)) {
            return trimmed;
        }
        long parsed;
        try {
            parsed = Long.parseLong(trimmed);
        } catch (NumberFormatException ex) {
            throw new BizException(name + " 非法：必须是正整数历史版本 id（来自 list-history 的 records[].nid）或 current（当前版）");
        }
        if (parsed <= 0) {
            throw new BizException(name + " 非法：必须是正整数历史版本 id 或 current");
        }
        return trimmed;
    }

    /**
     * 配置内容全文搜索（2026-11-20 REST 化下沉；语义自 MCP 实现逐字保留）：
     * 「按内容找配置」——候选集 = 可选 namespaceId（缺省=当前可见全部命名空间）×
     * 可选 group，逐份 {@link #getConfig} 做大小写不敏感子串匹配。
     *
     * <p>命中只回坐标 + 行号 + 前后 40 字符片段（密钥行只回坐标）；单次扫描上限
     * 500 份（{@code scanLimited} 如实标注）；单份失败计 errors 不连坐。
     * 完整语义与安全口径见 {@link ConfigContentSearcher}。
     *
     * <p><b>为什么是 default 方法</b>：搜索的取数原语就是本接口自身的
     * {@code listNamespaces / listConfigs / getConfig}（可见性、白名单、脱敏守卫同链
     * 复用、零旁路），编排没有第二个实现点——default 直接落在接口上，Default 实现
     * 与测试替身自动获得同一份行为。
     */
    default ConfigContentSearchResult searchContent(
            String keyword, String namespaceId, String group) {
        return ConfigContentSearcher.search(this, keyword, namespaceId, group);
    }

    /**
     * 某份配置当前的监听者列表（2026-11-20）：「改了配置，哪些实例还没收到」——
     * 排障配置推送延迟/漏更的第一手事实。
     *
     * <p><b>数据面能力探测 + 诚实降级</b>（判例同 {@link #listHistory}）：Nacos v1
     * 监听端点在 MSE 数据面上是否开放不确定。不可达（404 / 405 / 无权限 / 非 200 /
     * 响应形态不对）一律抛 {@code InfrastructureConfigCenterException(
     * LISTENER_NOT_AVAILABLE)}——调用方必须如实呈现「该数据面不支持监听者查询」，
     * <b>绝不</b>catch 成空列表伪造「没有实例在监听」（那会把推送故障误判成正常）。
     *
     * <p>字段防御性解析：地址/应用/agent 等数据面给什么取什么，缺失保留 null。
     */
    InfrastructureConfigListenersVO listConfigListeners(
            String namespaceId, String group, String dataId);

    /**
     * 发布一份配置（2026-11-21 配置写路径，乐观锁 md5 + casMd5）。
     *
     * <p>流程：坐标解析（与 {@link #getConfig} 同链）→ 生产判定（生产命名空间且
     * {@code infrastructure.config-center.allow-publish-production=false} 时抛
     * {@code PRODUCTION_PUBLISH_FORBIDDEN}，默认拒发）→ 重读远端原文并本地算 MD5 与
     * {@code request.baseMd5} 比对（不等即 {@code PUBLISH_CONFLICT}：远端内容已被修改，
     * 请刷新后重试）→ 以当前远端 MD5 作 casMd5 调数据面 {@code publishConfig} →
     * 成功后记 starter 内部审计（坐标摘要式，原文绝不进审计串）。
     *
     * <p>注意脱敏/截断链的 fail-closed 语义：生产读侧打码开着时，编辑器拿到的
     * baseMd5 是打码内容的 MD5，与远端原文 MD5 必然不等 → 发布恒冲突。这是有意的
     * （没看到全文就不该能覆盖写），不是缺陷。
     *
     * @return {@link InfrastructureConfigPublishResult}，md5 = 发布后内容的 MD5（hex 小写）
     *
     * <p><b>灰度（beta）形态（2026-11-22 betaIps 全链）</b>：{@code request.betaIps} 可空 =
     * 正式发布（既有语义零变化）；非空 = 灰度发布——内容只对列表内 IP 的客户端生效，
     * <b>正式内容不动</b>（Nacos v1 betaIps 请求头语义，生命周期与 CAS 语义见
     * {@code NacosDataPlaneClient#publishConfig(…, betaIps)} 契约注释：普通发布不清除
     * beta；服务端读远端读到的仍是正式内容，baseMd5 比对锁正式基线）。守卫链对灰度
     * **全量同样生效**（public 两道红线 / 组白名单 / 生产开关——灰度也是写）；形态非法
     * （非 IPv4 点分 / 空条目 / 超上限 20）在守卫链最前 BizException 400。审计成功行
     * reason_code 落 {@code PUBLISH_BETA} 标记（失败行维持失败短码）。
     */
    InfrastructureConfigPublishResult publish(InfrastructureConfigPublishRequest request);

    /**
     * 删除一份配置（2026-11-21 波10 DELETE 链）。
     *
     * <p>守卫链完整镜像 {@link #publish}：public 两道红线拒删（PUBLIC_WRITE_FORBIDDEN，
     * 无任何开关可放行——删除就是写入，红线一体）→ requireVisibleNamespace →
     * groupVisible → 生产拒删**独立开关**
     * {@code infrastructure.config-center.allow-delete-production}（默认拒，与
     * allow-publish-production 互不代开：发布误操作可回滚、删除恢复只能去数据面
     * 控制台捞 history，风险不同级）。
     *
     * <p><b>乐观锁（Nacos v1 DELETE 无 casMd5 → service 层模拟）</b>：先重读远端原文
     * → 本地算 MD5 与 {@code request.expectedMd5} 比对（不等即 {@code DELETE_CONFLICT}；
     * expectedMd5 可空=跳过比对的无锁删除，调用方明知而为之）→ DELETE → <b>删后回读
     * 404 校验兜底</b>（回读仍拿得到内容 → {@code DELETE_REJECTED}，没删掉却报成功
     * 是事故）。
     *
     * <p>注意脱敏/截断链的 fail-closed 语义（publish 同款，2026-11-21 波10 P2-10）：
     * {@code maskProductionSecrets=true} 时 GET 的 md5 基于打码内容，expectedMd5 与
     * 远端原文必不等 → DELETE_CONFLICT 恒触发（fail-closed 是设计：没看到全文就不该
     * 能删它），不是缺陷。
     *
     * <p><b>TOCTOU 窗口（诚实标注）</b>：比对与删除之间远端被并发修改时，本链删掉的
     * 是「别人的新版本」——Nacos v1 DELETE 协议没有条件删除参数，这个窗口在协议层
     * 闭合不了，只能靠 expectedMd5 比对缩小 + 删后回读兜底事后发现。判例：把
     * expectedMd5 留空（无锁删除）的调用方自行承担该窗口的全部风险。
     *
     * <p>预读读不到（CONFIG_NOT_FOUND）时如实上抛而不是幂等成功：调用方坐标系里它
     * 应该存在，静默「删成功」会把「坐标写错」藏成「已清理」。
     *
     * @return {@link InfrastructureConfigDeleteResult}，deletedMd5 = 被删内容的 MD5
     */
    InfrastructureConfigDeleteResult deleteConfig(InfrastructureConfigDeleteRequest request);

    /**
     * 一键回滚（2026-11-22）：把历史版本 {@code nid} 的原文以 CAS 发布为当前内容。
     *
     * <p>守卫链完整镜像 {@link #publish}：public 两道红线（PUBLIC_WRITE_FORBIDDEN——回滚
     * 就是写入，共享命名空间红线一体）→ requireVisibleNamespace → groupVisible → 生产拒
     * 与发布<b>同门开关</b> {@code infrastructure.config-center.allow-publish-production}
     * （默认拒，PRODUCTION_ROLLBACK_FORBIDDEN——回滚是覆盖写，风险同级，不另设第三开关）。
     *
     * <p>内容源 = {@code dataPlaneClient.getConfigHistoryContent(nid)} 的<b>未脱敏原文</b>：
     * 刻意不走 {@link #getHistoryContent}（那条链对生产命名空间打码/截断——把 {@code ******}
     * 发回数据面等于内容损坏）；原文绝不经手调用方往返。历史不可用抛
     * {@code HISTORY_NOT_AVAILABLE}（与 {@link #listHistory} 同语义，REST→409）。
     *
     * <p>乐观锁与 publish 同构：重读远端当前原文 → MD5 与 {@code request.expectedMd5}
     * （引号归一）比对，不等即 {@code ROLLBACK_CONFLICT}——回滚是覆盖写，绝不无锁盲滚
     * 把别人的新版本盖掉（因此 expectedMd5 必填，没有 delete 的「可空=无锁」契约位）。
     * 比对通过后以当前远端 MD5 作 casMd5 调 {@code publishConfig}（数据面侧最后一段锁）。
     *
     * <p>审计行 opType=ROLLBACK；成功行 reason_code 落 {@code ROLLBACK_FROM_nid_<nid>}
     * 溯源码（审计表没有 nid 列，「回滚到哪一版」只能记在那里），原文绝不进账。
     *
     * @return {@link InfrastructureConfigRollbackResult}，md5 = 回滚后内容（历史原文）的 MD5
     */
    InfrastructureConfigRollbackResult rollback(InfrastructureConfigRollbackRequest request);

    /**
     * 配置→资源位置反查（2026-11-22）：「这份配置被哪些资源位置引用」——资源位置 VO
     * 早有 →配置中心 的正向跳转，本方法补反向关联（事实源 infra_resource_catalog 的
     * 位置行，dataId 精确匹配；不再只有前端 dataId 子串检索这一条近似路）。
     *
     * <p><b>双权与诚实降级</b>：端点层钉 {@code infra:config:view}；资源侧读权限复用
     * 既有 {@link InfrastructureAccessScope} 判据链（不自造）——{@code viewAllowed=false}
     * 或资源目录上下文未装配时返回 {@code accessible=false} 空列表（诚实降级，不伪造
     * 「没有引用」）；查询异常 fail-closed 空列表 + errorCode（不 500）。
     *
     * <p><b>为什么是 default 方法</b>：反查的事实源是 catalog mapper（资源域依赖），
     * 配置中心可单独开门（{@code infrastructure.config-center.enabled=true}）而资源
     * 目录未装配——Default 实现在装配了目录上下文时覆写真行为，未装配（宿主替换实现、
     * 既有测试替身）自动获得「不可达」降级，判例同 {@link #searchContent} 的 default 下沉。
     *
     * @param namespaceId 可空 = 任意命名空间
     * @param group       可空 = 任意分组
     * @param dataId      必填（精确匹配）；空串由端点层 400 兜住
     * @param limit       上限（调用侧钳制，默认 20 上限 50）
     * @param access      资源侧权限判据（REST 层自安全上下文构造）
     */
    default InfrastructureConfigReferencingResourcesVO listReferencingResources(
            String namespaceId, String group, String dataId, int limit,
            InfrastructureAccessScope access) {
        return InfrastructureConfigReferencingResourcesVO.inaccessible();
    }
}
