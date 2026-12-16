package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogException;
import io.github.dengmeiluan.infra.dto.InfrastructureConnectionQuery;
import io.github.dengmeiluan.infra.dto.InfrastructureResourceQuery;
import io.github.dengmeiluan.infra.entity.InfrastructureSavedView;
import io.github.dengmeiluan.infra.mapper.InfrastructureSavedViewMapper;
import io.github.dengmeiluan.infra.spi.InfraUser;
import io.github.dengmeiluan.infra.spi.InfrastructureSecurityContext;
import io.github.dengmeiluan.infra.vo.InfrastructureSavedViewVO;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 「常用视图」的读写编排（Task 10 接通）——把一组筛选条件命名存下来，下次一键回到那里。
 *
 * <p>本类是 {@link InfrastructureSavedViewCodec} 的<b>第一个真实调用方</b>。
 * 在它出现之前，V13 那张表、它的实体、以及编解码器的
 * {@code encode / decode / toUrlFragment} 三个方法全部零调用——
 * 账本里记过多次的「死资产累积」，这条链路的接通点。</p>
 *
 * <h3>🔴 身份只来自安全上下文，这是结构性的而非纪律性的</h3>
 * <p>三个公开方法<b>都没有 userId 参数</b>，也没有任何重载能传进来：
 * 身份一律由 {@link InfrastructureSecurityContext#currentUser()} 取，
 * 且只取不可变的数字 id（口径同 V12 / {@code InfrastructureUserRecentService}）。
 * 从请求参数取 userId 等于让调用者自称是谁；把它做成「参数存在但服务层会覆盖」
 * 也不行——那种约束靠人记得，而这里靠签名。</p>
 *
 * <p>不退化到 username 的理由：用户改名后视图跟着名字走，名字被复用则等于把
 * 上一个人的视图交给下一个人。</p>
 *
 * <h3>🔴 权限被回收怎么办：不重新校验筛选值，理由如下（这是判断，不是遗漏）</h3>
 * <p>存下来的条件里含环境、实例名这些维度值。用户存视图时有权看，
 * 后来权限被收回了，读回视图要不要重新校验这些值？<b>不校验。</b>三条依据：</p>
 * <ol>
 *   <li><b>视图只是谓词，从不是能力。</b>套用一个视图仍然要走
 *       {@code InfrastructureConnectionController.list} → {@code InfrastructureConnectionService.list}
 *       那条路，视图只是在<b>调用者本就有权看到的结果集之上</b>再收窄一刀。
 *       权限没了，那条路自己会给空结果——fail-closed 已经成立，
 *       不需要在视图这一侧再做一遍。</li>
 *   <li><b>今天的连接列表<b>没有</b>行级授权</b>：{@code InfrastructureConnectionService.list(query)}
 *       的签名里根本没有用户参数，{@code currentUser()} 只用于审计。
 *       也就是说「权限被回收」今天<b>只有一种形态</b>——丢掉
 *       {@code infra:connection:view}。而本服务的端点由<b>同一个</b>权限串把门
 *       （由 {@code InfrastructureSavedViewControllerTest} 机械比对两处注解），
 *       所以每次读视图时那个权限<b>已经被重新校验过了</b>。</li>
 *   <li>今天没有「可以看 prod 但不能看 uat」这种维度级权限，
 *       也就<b>没有更细的东西可校验</b>。为它现编一套判据，是发明一个本模块
 *       不存在的授权模型——与 V13 不加 {@code shared} 列、Task 8c 把
 *       {@code RESOURCE} 挡在可读白名单外，是同一处已知缺口的同一种处理。</li>
 * </ol>
 * <p><b>残余，如实记录</b>：用户能读回<b>自己当初敲进去的那些字符串</b>。
 * 那是他自己输入的记忆，不是系统当前状态的披露——它不告诉他那个实例是否还在、
 * 也不涉及任何其他用户的数据。<b>真正需要动作的那天</b>是行级/维度级授权被引入
 * （即 RESOURCE 那处缺口被补上）的那天：届时正确的落点仍然是<b>套用路径</b>
 * （列表查询按行授权），而不是视图的读路径，因为视图始终只是谓词。</p>
 *
 * <h3>读失败不降级为空列表（与 {@code InfrastructureUserRecentService} 刻意相反）</h3>
 * <p>那个服务读失败返回空列表，理由是「命令面板的空态与一条都没有是同一个界面」。
 * <b>本服务不能这么做</b>：视图是用户<b>亲手存下来的东西</b>，
 * 把读失败显示成「你还没有常用视图」是在告诉用户他的数据没了。
 * 一个诚实的 500 比一个撒谎的空态好——他会重试，而不是重新建一遍。</p>
 *
 * <p><b>不加 {@code @Transactional}</b>：本模块 PG 数据源与宿主 {@code @Primary}
 * MySQL 事务管理器不同源（{@code InfrastructureConnectionSnapshotStoreImpl:72-73}
 * 的 2.0.5 事故），加了只会得到一个名存实亡的事务。三个方法各自都是单条语句，
 * 之间没有需要原子性的组合。</p>
 *
 * <p>Java 8：无 {@code record} / {@code Set.of} / {@code List.of} / {@code var} /
 * {@code isBlank()} / 文本块 / {@code Stream.toList()}。</p>
 */
@Service
public class InfrastructureSavedViewService {

    private static final Logger log = LoggerFactory.getLogger(InfrastructureSavedViewService.class);

    /**
     * 视图名长度上限，与 V13 的 {@code name VARCHAR(128)} 一致。
     *
     * <p>在 Java 侧先挡住而不是让 DB 报错：超长撞到列宽会得到一个数据库层异常
     * （PG 是 {@code value too long for type character varying(128)}），
     * 那是个 500 加一句用户看不懂的英文；这里挡住是 400 加一句可执行的话。</p>
     */
    public static final int MAX_NAME_LENGTH = 128;

    /**
     * 每个用户每个页面域的视图数上限。
     *
     * <p><b>为什么需要它</b>：保存端点由 {@code infra:connection:view} 把门——
     * 一个只读用户必须能给自己的筛选条件加书签，那是这个功能存在的理由之一，
     * 要求更高的权限是错的。代价是「读级权限可以无限写行」，而 V13 没有任何
     * 行数约束。所以这个上界不是产品需求，是<b>把上面那个权限选择的代价补掉</b>：
     * 不封顶就是给每个能登录的人一个无限增长的写口。</p>
     *
     * <p>取值只需<b>明显高于人工整理上限</b>——没有人会去维护 100 个命名筛选条件，
     * 而 100 行对表毫无压力。它不是用来管理用户的，是用来封顶的。</p>
     *
     * <p><b>已知 UX 残余</b>：撞上上限返回的是 {@code INVALID_REQUEST} 的通用安全文案
     * （本模块的错误码刻意不回显细节），用户看不到「视图太多了」。
     * 前端可以靠列表长度自行预警，但那需要把这个常量也送到前端去，本任务未做。</p>
     */
    public static final int MAX_VIEWS_PER_SCOPE = 100;

    private final InfrastructureSavedViewMapper savedViewMapper;
    private final InfrastructureSecurityContext securityContext;

    public InfrastructureSavedViewService(InfrastructureSavedViewMapper savedViewMapper,
                                          InfrastructureSecurityContext securityContext) {
        if (savedViewMapper == null) {
            throw new IllegalArgumentException("Saved view mapper is required");
        }
        if (securityContext == null) {
            throw new IllegalArgumentException("Security context is required");
        }
        this.savedViewMapper = savedViewMapper;
        this.securityContext = securityContext;
    }

    /**
     * 当前用户在某个页面域下的全部视图，按名升序（由唯一键那棵树直接给出）。
     *
     * <p>无身份返回空列表：那与「一条视图都没存过」是同一个界面，
     * 不该在打开列表这件事上弹错误。读库失败<b>不</b>降级——见类注释。</p>
     *
     * @param scope 页面域；必须在 {@link InfrastructureSavedViewCodec#supportedScopes()} 内
     */
    public List<InfrastructureSavedViewVO> list(String scope) {
        String validScope = requireSupportedScope(scope);
        String userId = currentUserId();
        if (userId == null) {
            return Collections.emptyList();
        }
        return toVos(savedViewMapper.listByUserAndScope(userId, validScope));
    }

    /**
     * 把一组连接页筛选条件存成当前用户的常用视图。<b>同名即覆盖条件</b>——用户填了一个
     * 已存在的名字，意图就是「用新条件替换它」（见 mapper 的 upsert 说明）。
     *
     * @param scope 页面域；必须是 {@link InfrastructureSavedViewCodec#SCOPE_CONNECTIONS}——
     *              连接查询对象配连接域的编解码器，错配域写进去的行读回时按另一套维度表
     *              解，结果是「存了个视图，打开什么也没有」（域×类型一致性校验）
     * @param name  用户起的名字；两端空白会被 trim 掉——不 trim 的话
     *              {@code "生产异常"} 与 {@code " 生产异常"} 是唯一键上的两个不同值，
     *              用户会在列表里看到两个长得一模一样的条目
     * @param query 筛选条件；{@code null} 视同「无条件」，编出 {@code {}}
     *              （「全量」也是一个合法的视图）
     * @return 刚保存的视图；{@code id} 由再读一次拿到（upsert 无法可靠回填自增主键）
     */
    public InfrastructureSavedViewVO save(String scope, String name,
                                          InfrastructureConnectionQuery query) {
        String validScope = requireScopeIs(scope,
                InfrastructureSavedViewCodec.SCOPE_CONNECTIONS);
        return doSave(validScope, name, InfrastructureSavedViewCodec.encode(query));
    }

    /**
     * 资源定位页的对应重载：同一套封顶/upsert/回读编排，只是筛选面与编码器换成
     * {@link InfrastructureResourceQuery} / {@code encodeResource}。
     *
     * @param scope 必须是 {@link InfrastructureSavedViewCodec#SCOPE_RESOURCE_LOCATOR}
     *              （域×类型一致性校验，理由同 {@link #save}）
     */
    public InfrastructureSavedViewVO saveResourceLocator(String scope, String name,
                                                        InfrastructureResourceQuery query) {
        String validScope = requireScopeIs(scope,
                InfrastructureSavedViewCodec.SCOPE_RESOURCE_LOCATOR);
        return doSave(validScope, name, InfrastructureSavedViewCodec.encodeResource(query));
    }

    /** 两个保存重载的共用编排：校验名/身份 → 封顶判定 → upsert → 回读拿 id。 */
    private InfrastructureSavedViewVO doSave(String validScope, String name, String filterJson) {
        String validName = requireValidName(name);
        String userId = requireCurrentUserId();

        // 先读一次：既做封顶判定，也顺带回答「这是新名字还是覆盖已有视图」。
        // 只有新名字才会让行数增长，覆盖不该被上限挡住——否则撞到上限的用户
        // 连「修正一个已有视图」都做不了，那是把封顶变成了封死。
        List<InfrastructureSavedViewVO> existing = toVos(
                savedViewMapper.listByUserAndScope(userId, validScope));
        if (!containsName(existing, validName) && existing.size() >= MAX_VIEWS_PER_SCOPE) {
            throw new InfrastructureCatalogException(InfrastructureCatalogErrorCode.INVALID_REQUEST);
        }

        InfrastructureSavedView view = new InfrastructureSavedView();
        view.setUserId(userId);
        view.setScope(validScope);
        view.setName(validName);
        view.setFilterJson(filterJson);
        savedViewMapper.upsert(view);

        // 再读一次只为拿 id：upsert 走 ON CONFLICT，命中冲突分支时 useGeneratedKeys
        // 回填的是「本次没插入的那行」的主键（各方言行为还不一致），不可靠。
        // 读一次是确定的，且顺带让出参与「列表里那一行」逐字同源。
        for (InfrastructureSavedViewVO saved
                : toVos(savedViewMapper.listByUserAndScope(userId, validScope))) {
            if (validName.equals(saved.getName())) {
                return saved;
            }
        }
        // 走到这里意味着刚写进去的行读不回来——不假装成功，让调用者看到异常。
        throw new IllegalStateException("常用视图已写入但读不回来：" + validName);
    }

    /**
     * 删除当前用户的一个视图。
     *
     * @param id 视图主键
     * @return {@code true} 表示确实删掉了一行；{@code false} <b>刻意同时覆盖</b>
     *         「这个 id 不存在」与「这个 id 不是你的」两种情况——区分开就等于
     *         给出一个探测他人视图 id 是否存在的口子
     */
    public boolean delete(Long id) {
        if (id == null) {
            return false;
        }
        return savedViewMapper.deleteByIdAndUser(id, requireCurrentUserId()) > 0;
    }

    // ------------------------------------------------------------------ 内部

    /**
     * 行转 VO。<b>逐行独立解码</b>：一行的 {@code filterJson} 坏掉只让<b>那一个</b>视图
     * 的 {@code urlFragment} 为 null，不把整个列表变成一个 500。
     *
     * <p>这不是「静默降级」——{@link InfrastructureSavedViewCodec#decode} 对结构损坏
     * 抛异常是对的（静默返回无条件会让用户打开坏视图却看到全量列表，误以为筛选生效），
     * 而这里把那个异常收敛到<b>单行</b>并以 {@code urlFragment == null} 显式暴露出去。
     * 正常行永不为 null（连无条件的视图也得到非空的 {@code #/connections?}），
     * 所以 null 是一个可被前端识别的信号，不是一个假装成功的兜底。</p>
     */
    private static List<InfrastructureSavedViewVO> toVos(List<InfrastructureSavedView> rows) {
        List<InfrastructureSavedViewVO> vos = new ArrayList<InfrastructureSavedViewVO>();
        if (rows == null) {
            return vos;
        }
        for (InfrastructureSavedView row : rows) {
            if (row == null) {
                continue;
            }
            InfrastructureSavedViewVO vo = new InfrastructureSavedViewVO();
            vo.setId(row.getId());
            vo.setScope(row.getScope());
            vo.setName(row.getName());
            vo.setFilterJson(row.getFilterJson());
            vo.setUrlFragment(urlFragmentOrNull(row));
            vos.add(vo);
        }
        return vos;
    }

    private static boolean containsName(List<InfrastructureSavedViewVO> views, String name) {
        for (InfrastructureSavedViewVO view : views) {
            if (name.equals(view.getName())) {
                return true;
            }
        }
        return false;
    }

    private static String urlFragmentOrNull(InfrastructureSavedView row) {
        try {
            if (InfrastructureSavedViewCodec.SCOPE_RESOURCE_LOCATOR.equals(row.getScope())) {
                return InfrastructureSavedViewCodec.resourceUrlFragment(
                        InfrastructureSavedViewCodec.decodeResource(row.getFilterJson()));
            }
            return InfrastructureSavedViewCodec.toUrlFragment(
                    InfrastructureSavedViewCodec.decode(row.getFilterJson()));
        } catch (RuntimeException ex) {
            log.debug("[Infrastructure] 常用视图的筛选条件解不开，该行 urlFragment 置空：id={}",
                    row.getId(), ex);
            return null;
        }
    }

    /**
     * 页面域白名单校验（读路径 {@link #list} 用）。<b>不靠 CHECK 兜</b>：撞上 CHECK
     * 得到的是一个数据库层异常（500 + 约束名），而这里给的是 400。更要紧的是语义——
     * 白名单的正本是 {@link InfrastructureSavedViewCodec#supportedScopes()}
     * （有编解码器的域），CHECK 只是它在 DDL 上的影子。
     */
    private static String requireSupportedScope(String scope) {
        String trimmed = scope == null ? "" : scope.trim();
        if (!InfrastructureSavedViewCodec.supportedScopes().contains(trimmed)) {
            // 不回显非法值原文：口径同 InfrastructureExceptionHandler 的安全文案
            throw new InfrastructureCatalogException(InfrastructureCatalogErrorCode.INVALID_REQUEST);
        }
        return trimmed;
    }

    /**
     * 写路径的域×类型一致性校验：域必须在白名单内，<b>且</b>必须与本重载绑定的
     * 查询类型一致。第二个页面域出现后，同一个 scope 白名单背后有了两套编解码器，
     * 「连接查询对象存进资源域」写进去的行读回时按资源维度表解——维度名对不上，
     * 静默丢失全部筛选。这里在写入前把错配挡成 400。
     */
    private static String requireScopeIs(String scope, String expectedScope) {
        String validScope = requireSupportedScope(scope);
        if (!expectedScope.equals(validScope)) {
            throw new InfrastructureCatalogException(InfrastructureCatalogErrorCode.INVALID_REQUEST);
        }
        return validScope;
    }

    private static String requireValidName(String name) {
        // Java 8 无 isBlank()
        String trimmed = name == null ? "" : name.trim();
        if (trimmed.isEmpty() || trimmed.length() > MAX_NAME_LENGTH) {
            throw new InfrastructureCatalogException(InfrastructureCatalogErrorCode.INVALID_REQUEST);
        }
        return trimmed;
    }

    /**
     * 写路径的身份：取不到就<b>拒绝写</b>，不猜。
     *
     * <p>端点已有 {@code @PreAuthorize} 把门，理论上到这里必有身份；
     * 但宿主完全可以「按 token 里的角色放行」却没在 {@code InfraUser} 里填 id。
     * 那种情况下继续写就得凭空编一个归属——宁可 403。</p>
     */
    private String requireCurrentUserId() {
        String userId = currentUserId();
        if (userId == null) {
            throw new InfrastructureCatalogException(
                    InfrastructureCatalogErrorCode.SCOPE_FORBIDDEN);
        }
        return userId;
    }

    private String currentUserId() {
        InfraUser user = securityContext.currentUser();
        if (user == null || user.getId() == null) {
            return null;
        }
        return String.valueOf(user.getId());
    }
}
