package io.github.dengmeiluan.infra.core;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogException;
import io.github.dengmeiluan.infra.dto.InfrastructureConnectionQuery;
import io.github.dengmeiluan.infra.entity.InfrastructureSavedView;
import io.github.dengmeiluan.infra.mapper.InfrastructureSavedViewMapper;
import io.github.dengmeiluan.infra.spi.InfraUser;
import io.github.dengmeiluan.infra.spi.InfrastructureSecurityContext;
import io.github.dengmeiluan.infra.vo.InfrastructureSavedViewVO;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 「常用视图」服务层（Task 10 接通）。本类守两类东西：
 *
 * <ol>
 *   <li><b>身份来路</b>——三个公开方法都没有 {@code userId} 参数，所以「身份取自
 *       安全上下文」在签名上已经成立；这里要证的是它<b>取对了</b>：
 *       换一个登录者，读到/删到的东西必须跟着换。</li>
 *   <li><b>编解码器真的被调用了</b>，且落库字节与
 *       {@link InfrastructureSavedViewCodec#encode} 逐字相同——抄一份编码逻辑进服务层
 *       会让「同一组条件永远编码一致」这个前提悄悄失效。</li>
 * </ol>
 *
 * <p><b>假 mapper 是一个真的按 {@code user_id} 隔离的内存表</b>，不是记录调用参数的
 * 桩：桩只能证明「服务层传了某个串」，而这里要证的是「传的是<b>当前登录者</b>的串」。
 * 假 mapper 的隔离逻辑与 XML 的 WHERE 子句同语义，两者一起被
 * {@code SavedViewSqlExecutionTest}（真 MyBatis + 真库跑正本 SQL）钉住，
 * 所以这里的隔离断言不是自说自话。</p>
 */
class InfrastructureSavedViewServiceTest {

    private static final String CONNECTIONS = InfrastructureSavedViewCodec.SCOPE_CONNECTIONS;

    private final FakeMapper mapper = new FakeMapper();
    private final MutableSecurityContext security = new MutableSecurityContext();
    private final InfrastructureSavedViewService service =
            new InfrastructureSavedViewService(mapper, security);

    // ---------------------------------------------------------------- 权限隔离

    /**
     * 🔴 <b>A 读不到 B 的视图</b>。服务层这一侧的证人：
     * 换一个登录者，{@code list()} 的结果整个换掉。
     */
    @Test
    void oneUserNeverSeesAnotherUsersViews() {
        login(7L);
        service.save(CONNECTIONS, "生产异常", queryOf("prod"));
        login(8L);
        service.save(CONNECTIONS, "测试环境", queryOf("uat"));

        login(7L);
        assertEquals(Arrays.asList("生产异常"), names(service.list(CONNECTIONS)));
        login(8L);
        assertEquals(Arrays.asList("测试环境"), names(service.list(CONNECTIONS)),
                "换了登录者却读到上一个人的视图——userId 不是从安全上下文取的");
        login(9L);
        assertTrue(service.list(CONNECTIONS).isEmpty(),
                "一个没存过视图的用户读到了东西，那只能是别人的");
    }

    /**
     * 🔴 <b>A 删不掉 B 的视图</b>，哪怕手里就拿着 B 那行的 id。
     * id 是自增的，猜它不需要任何技巧。
     */
    @Test
    void oneUserCannotDeleteAnotherUsersViewEvenKnowingItsId() {
        login(8L);
        Long bobsViewId = service.save(CONNECTIONS, "B 的私有视图", queryOf("uat")).getId();
        assertNotNull(bobsViewId);

        login(7L);
        assertFalse(service.delete(bobsViewId),
                "A 删掉了 B 的视图——DELETE 必须把 user_id 一起写进条件");

        login(8L);
        assertEquals(1, service.list(CONNECTIONS).size(), "B 的视图被别人删掉了");
        // 反向：本人删得掉，否则上面那个 false 只是「这条路根本删不动任何东西」
        assertTrue(service.delete(bobsViewId), "本人也删不掉自己的视图——上面那个 false 什么也没证明");
        assertTrue(service.list(CONNECTIONS).isEmpty());
    }

    /**
     * 删除不存在的 id 与删除别人的 id <b>返回同一个结果</b>。
     * 区分开就等于给出一个探测他人视图 id 是否存在的口子。
     */
    @Test
    void deletingSomebodyElsesIdIsIndistinguishableFromDeletingANonexistentOne() {
        login(8L);
        Long bobsViewId = service.save(CONNECTIONS, "B 的私有视图", queryOf("uat")).getId();

        login(7L);
        assertEquals(service.delete(999999L), service.delete(bobsViewId),
                "「不存在」与「不是你的」返回了不同结果——那是一个存在性探测口子");
    }

    /** 视图名的唯一性按用户分割：两个人可以各有一个叫「生产异常」的视图。 */
    @Test
    void twoUsersCanEachHaveAViewWithTheSameName() {
        login(7L);
        service.save(CONNECTIONS, "生产异常", queryOf("prod"));
        login(8L);
        service.save(CONNECTIONS, "生产异常", queryOf("uat"));

        login(7L);
        assertEquals("{\"environments\":[\"prod\"]}",
                service.list(CONNECTIONS).get(0).getFilterJson(),
                "同名视图串味了——唯一键必须含 user_id");
    }

    /** 未登录：读返回空列表（与「一条都没存过」同一个界面），写与删一律 403。 */
    @Test
    void withoutAnIdentityReadsAreEmptyAndWritesAreRefused() {
        security.user = null;
        assertTrue(service.list(CONNECTIONS).isEmpty());
        assertEquals(InfrastructureCatalogErrorCode.SCOPE_FORBIDDEN,
                assertThrows(InfrastructureCatalogException.class,
                        () -> service.save(CONNECTIONS, "x", queryOf("prod"))).getErrorCode());
        assertEquals(InfrastructureCatalogErrorCode.SCOPE_FORBIDDEN,
                assertThrows(InfrastructureCatalogException.class,
                        () -> service.delete(1L)).getErrorCode());
    }

    /**
     * 宿主放行了请求但没在 {@link InfraUser} 里填 id —— 不能凭空编一个归属。
     * 这不是假想：{@code @PreAuthorize} 校的是权限串，与 id 是否填了无关。
     */
    @Test
    void anAuthenticatedUserWithoutANumericIdCannotWriteEither() {
        security.user = new InfraUser(null, "someone", permissions());
        assertTrue(service.list(CONNECTIONS).isEmpty());
        assertEquals(InfrastructureCatalogErrorCode.SCOPE_FORBIDDEN,
                assertThrows(InfrastructureCatalogException.class,
                        () -> service.save(CONNECTIONS, "x", queryOf("prod"))).getErrorCode());
    }

    // ---------------------------------------------------------------- 编解码

    /** 落库的 filter_json 必须与编解码器的输出逐字相同——服务层不许另抄一份编码。 */
    @Test
    void theStoredFilterJsonIsByteIdenticalToTheCodecOutput() {
        login(7L);
        InfrastructureConnectionQuery query = queryOf("prod");
        query.setHealthStates(Arrays.asList("BLOCKED"));
        query.setKeyword("  行情  ");

        service.save(CONNECTIONS, "生产异常", query);

        assertEquals(InfrastructureSavedViewCodec.encode(query),
                service.list(CONNECTIONS).get(0).getFilterJson(),
                "落库字节与 InfrastructureSavedViewCodec.encode 不一致——"
                        + "「同一组条件永远编码一致」这个前提已经失效");
    }

    /** 分页不入编码：存视图的人不该分享出一个停在第 7 页的链接。 */
    @Test
    void pagingNeverLeaksIntoTheStoredFilter() {
        login(7L);
        InfrastructureConnectionQuery query = queryOf("prod");
        query.setPageNum(7);
        query.setPageSize(50);
        service.save(CONNECTIONS, "生产异常", query);

        String stored = service.list(CONNECTIONS).get(0).getFilterJson();
        assertFalse(stored.contains("page"), "分页被编进了 filter_json：" + stored);
    }

    /** 无条件也是一个合法视图（「全量」），编出 {@code {}}，且 urlFragment 非空。 */
    @Test
    void aViewWithNoConditionsIsStillAValidView() {
        login(7L);
        InfrastructureSavedViewVO saved = service.save(CONNECTIONS, "全部连接", null);
        assertEquals("{}", saved.getFilterJson());
        assertEquals("#/connections?", saved.getUrlFragment(),
                "无条件的视图也必须有非空 urlFragment —— null 被保留给「解不开」这一种含义");
    }

    /** 出参的 urlFragment 与编解码器同源，不是服务层另拼的。 */
    @Test
    void theUrlFragmentComesFromTheCodecRatherThanBeingReassembled() {
        login(7L);
        InfrastructureConnectionQuery query = queryOf("prod");
        query.setKeyword("行情");
        InfrastructureSavedViewVO saved = service.save(CONNECTIONS, "生产行情", query);

        assertEquals(InfrastructureSavedViewCodec.toUrlFragment(query), saved.getUrlFragment());
    }

    /**
     * 🔴 一行的 filter_json 坏掉，只让<b>那一行</b>的 urlFragment 为 null，
     * 不把整个列表变成 500。
     *
     * <p>「一条坏数据不该放大成整体故障」是 Task 6 那条约束；
     * 而 null 是<b>显式信号</b>而非假装成功的兜底——正常行永不为 null。</p>
     */
    @Test
    void oneCorruptRowOnlyLosesItsOwnUrlFragment() {
        login(7L);
        service.save(CONNECTIONS, "好视图", queryOf("prod"));
        mapper.corrupt("7", CONNECTIONS, "坏视图", "{这不是 JSON");

        List<InfrastructureSavedViewVO> views = service.list(CONNECTIONS);
        assertEquals(Arrays.asList("坏视图", "好视图"), names(views),
                "列表整个塌了——一行坏数据放大成了整体故障");
        assertNull(views.get(0).getUrlFragment(), "坏行的 urlFragment 必须为 null");
        assertNotNull(views.get(0).getFilterJson(),
                "坏行的原文仍要出参，否则没人查得清它到底坏在哪");
        assertNotNull(views.get(1).getUrlFragment(), "好行被坏行带下水了");
    }

    // ---------------------------------------------------------------- 入参守卫

    /** 名字两端的空白必须 trim：否则「生产异常」与「 生产异常」是唯一键上的两个值。 */
    @Test
    void theNameIsTrimmedSoPaddingDoesNotCreateALookalikeSecondView() {
        login(7L);
        service.save(CONNECTIONS, "  生产异常  ", queryOf("prod"));
        service.save(CONNECTIONS, "生产异常", queryOf("uat"));

        List<InfrastructureSavedViewVO> views = service.list(CONNECTIONS);
        assertEquals(1, views.size(),
                "空白差异造出了第二个视图，用户会在列表里看到两个长得一模一样的条目");
        assertEquals("生产异常", views.get(0).getName());
    }

    /** 空名、纯空白名、超过列宽的名字一律 400，不留给 DB 报 500。 */
    @Test
    void blankAndOverlongNamesAreRejectedBeforeTouchingTheDatabase() {
        login(7L);
        for (String bad : Arrays.asList(null, "", "   ",
                repeat('x', InfrastructureSavedViewService.MAX_NAME_LENGTH + 1))) {
            assertEquals(InfrastructureCatalogErrorCode.INVALID_REQUEST,
                    assertThrows(InfrastructureCatalogException.class,
                            () -> service.save(CONNECTIONS, bad, queryOf("prod"))).getErrorCode(),
                    "非法视图名被放过了：" + bad);
        }
        assertTrue(mapper.rows.isEmpty(), "非法入参已经写到库里了");
        // 刚好等于列宽是合法的——上界不能写成开区间
        assertNotNull(service.save(CONNECTIONS,
                repeat('x', InfrastructureSavedViewService.MAX_NAME_LENGTH), queryOf("prod")));
    }

    /**
     * 页面域白名单：没有编解码器的域一律 400。
     *
     * <p>放宽它却不加编解码器，结果是能存进去、读回来解不开的行——
     * 用户存了个视图，打开时什么也没有（V13 文件头的原话）。</p>
     */
    @Test
    void scopesWithoutACodecAreRejected() {
        login(7L);
        for (String bad : Arrays.asList(null, "", "resources", "CONNECTIONS")) {
            assertEquals(InfrastructureCatalogErrorCode.INVALID_REQUEST,
                    assertThrows(InfrastructureCatalogException.class,
                            () -> service.save(bad, "x", queryOf("prod"))).getErrorCode(),
                    "非法页面域被放过了：" + bad);
            assertThrows(InfrastructureCatalogException.class, () -> service.list(bad),
                    "读路径没有校验页面域：" + bad);
        }
    }

    /**
     * 白名单的正本是编解码器，不是本类里的硬编码：遍历
     * {@link InfrastructureSavedViewCodec#supportedScopes()} 逐个必须被放行。
     * 将来加了资源页视图，这条会自动覆盖它。
     */
    @Test
    void everyScopeThatHasACodecIsAccepted() {
        login(7L);
        for (String scope : InfrastructureSavedViewCodec.supportedScopes()) {
            assertNotNull(service.save(scope, "视图-" + scope, queryOf("prod")),
                    "有编解码器的页面域被挡在门外：" + scope);
        }
    }

    /** 同名保存第二次覆盖条件，而不是追加一行。 */
    @Test
    void savingTheSameNameTwiceOverwritesTheFilter() {
        login(7L);
        service.save(CONNECTIONS, "生产异常", queryOf("prod"));
        service.save(CONNECTIONS, "生产异常", queryOf("uat"));

        List<InfrastructureSavedViewVO> views = service.list(CONNECTIONS);
        assertEquals(1, views.size(), "同名保存追加了新行");
        assertEquals("{\"environments\":[\"uat\"]}", views.get(0).getFilterJson(),
                "改完筛选点保存，打开还是旧条件");
    }

    /**
     * 🔴 封顶：撞上 {@link InfrastructureSavedViewService#MAX_VIEWS_PER_SCOPE} 后
     * <b>新名字</b>被拒。
     *
     * <p>这个上界不是产品需求，是把「保存端点由读级权限 {@code infra:connection:view}
     * 把门」这个选择的代价补掉——不封顶就是给每个能登录的人一个无限增长的写口。</p>
     */
    @Test
    void newViewsAreRefusedOnceThePerScopeCapIsReached() {
        login(7L);
        for (int i = 0; i < InfrastructureSavedViewService.MAX_VIEWS_PER_SCOPE; i++) {
            service.save(CONNECTIONS, "视图-" + i, queryOf("prod"));
        }
        assertEquals(InfrastructureSavedViewService.MAX_VIEWS_PER_SCOPE,
                service.list(CONNECTIONS).size(), "封顶前就少存了几个——上界写成了开区间");

        assertEquals(InfrastructureCatalogErrorCode.INVALID_REQUEST,
                assertThrows(InfrastructureCatalogException.class,
                        () -> service.save(CONNECTIONS, "第 101 个", queryOf("uat"))).getErrorCode(),
                "撞上上限还能继续新增——读级权限就有了一个无限增长的写口");

        // 另一个用户不受影响：上界是每人每域，不是全表
        login(8L);
        assertNotNull(service.save(CONNECTIONS, "B 的第一个视图", queryOf("prod")),
                "上界被算成了全表的，一个用户存满就把所有人挡在门外");
    }

    /**
     * 🔴 撞上上限后，<b>覆盖已有视图仍然可以</b>。
     *
     * <p>封顶只该阻止行数增长。若连覆盖也一起挡掉，撞到上限的用户会连
     * 「修正一个已有视图」都做不了——那是把封顶变成了封死，
     * 而他唯一的出路是先删一个，凭什么？</p>
     */
    @Test
    void hittingTheCapStillAllowsOverwritingAnExistingView() {
        login(7L);
        for (int i = 0; i < InfrastructureSavedViewService.MAX_VIEWS_PER_SCOPE; i++) {
            service.save(CONNECTIONS, "视图-" + i, queryOf("prod"));
        }
        assertNotNull(service.save(CONNECTIONS, "视图-0", queryOf("uat")),
                "撞上上限后连覆盖已有视图都被挡了——封顶变成了封死");
        assertEquals("{\"environments\":[\"uat\"]}",
                service.list(CONNECTIONS).get(0).getFilterJson());
        assertEquals(InfrastructureSavedViewService.MAX_VIEWS_PER_SCOPE,
                service.list(CONNECTIONS).size(), "覆盖动作让行数变了");
    }

    // ---------------------------------------------------------------- 序列化

    /**
     * 🔴 VO 进 HTTP 响应体必须序列化出字段，而不是 <code>{}</code>。
     *
     * <p>本模块有手写值对象用<b>无 {@code get} 前缀</b>的访问器
     * （{@code InfrastructureHealthVerdict#state()}），那种形态 Jackson 默认不识别，
     * 会把整个对象<b>静默序列化成空壳</b>——不报错，前端拿到 <code>{}</code>。
     * 所以这条断言真调 {@code ObjectMapper}，不靠肉眼看注解。</p>
     *
     * <p>用<b>裸</b> {@code ObjectMapper}（不注册任何模块）是刻意的：本 VO 不含
     * {@code java.time} 字段，所以它在「宿主没注册 JavaTimeModule」的环境下也能出参。
     * 哪天有人往 VO 加了时间列，这条会立刻炸，那是提醒而不是噪音。</p>
     */
    @Test
    void voSerializesFieldsRatherThanAnEmptyObject() throws Exception {
        login(7L);
        InfrastructureSavedViewVO saved = service.save(CONNECTIONS, "生产异常", queryOf("prod"));

        String json = new ObjectMapper().writeValueAsString(saved);
        assertFalse("{}".equals(json), "VO 被静默序列化成了空壳，前端拿不到任何字段");
        for (String field : Arrays.asList(
                "\"id\":", "\"scope\":", "\"name\":", "\"filterJson\":", "\"urlFragment\":")) {
            assertTrue(json.contains(field), "出参缺字段 " + field + "：" + json);
        }
        // 内部标识不得出参：回显它会诱导前端把它当参数传回来
        assertFalse(json.contains("userId"), "userId 泄进了响应体：" + json);
    }

    /** 列表整体也要能进响应体（泛型集合是另一条 Jackson 路径）。 */
    @Test
    void theWholeListSerializesToo() throws Exception {
        login(7L);
        service.save(CONNECTIONS, "生产异常", queryOf("prod"));
        String json = new ObjectMapper().writeValueAsString(service.list(CONNECTIONS));
        assertTrue(json.contains("生产异常") && json.contains("urlFragment"), json);
    }

    // ---------------------------------------------------------------- 构造守卫

    @Test
    void requiredCollaboratorsAreRejectedWhenMissing() {
        assertThrows(IllegalArgumentException.class,
                () -> new InfrastructureSavedViewService(null, security));
        assertThrows(IllegalArgumentException.class,
                () -> new InfrastructureSavedViewService(mapper, null));
    }

    // ---------------------------------------------------------------- 脚手架

    private void login(long id) {
        security.user = new InfraUser(id, "user-" + id, permissions());
    }

    private static Set<String> permissions() {
        Set<String> perms = new HashSet<String>();
        perms.add("infra:connection:view");
        return perms;
    }

    private static InfrastructureConnectionQuery queryOf(String environment) {
        InfrastructureConnectionQuery query = new InfrastructureConnectionQuery();
        query.setEnvironments(Arrays.asList(environment));
        return query;
    }

    private static List<String> names(List<InfrastructureSavedViewVO> views) {
        List<String> names = new ArrayList<String>();
        for (InfrastructureSavedViewVO view : views) {
            names.add(view.getName());
        }
        return names;
    }

    /** Java 8 无 {@code String.repeat}。 */
    private static String repeat(char c, int times) {
        StringBuilder sb = new StringBuilder(times);
        for (int i = 0; i < times; i++) {
            sb.append(c);
        }
        return sb.toString();
    }

    private static final class MutableSecurityContext implements InfrastructureSecurityContext {
        private InfraUser user;

        @Override
        public InfraUser currentUser() {
            return user;
        }

        @Override
        public InfraUser authenticateToken(String token) {
            throw new UnsupportedOperationException("本测试只走 HTTP 链路");
        }
    }

    /**
     * 按 {@code user_id} 真隔离的内存表，语义与 XML 的 WHERE 子句一致：
     * 唯一键 {@code (userId, scope, name)}、读按 {@code (userId, scope)} 过滤并按名升序、
     * 删按 {@code (id, userId)} 匹配。
     *
     * <p>刻意<b>不是</b>记录调用参数的桩：桩只能证明「服务层传了某个串」，
     * 而这里要证的是「传的是当前登录者的串」——那需要一个会因为串不对而
     * 真的查不到东西的表。</p>
     */
    private static final class FakeMapper implements InfrastructureSavedViewMapper {
        private final List<InfrastructureSavedView> rows =
                new ArrayList<InfrastructureSavedView>();
        private long nextId = 1L;

        @Override
        public int upsert(InfrastructureSavedView view) {
            for (InfrastructureSavedView row : rows) {
                if (row.getUserId().equals(view.getUserId())
                        && row.getScope().equals(view.getScope())
                        && row.getName().equals(view.getName())) {
                    row.setFilterJson(view.getFilterJson());
                    return 1;
                }
            }
            InfrastructureSavedView stored = new InfrastructureSavedView();
            stored.setId(nextId++);
            stored.setUserId(view.getUserId());
            stored.setScope(view.getScope());
            stored.setName(view.getName());
            stored.setFilterJson(view.getFilterJson());
            rows.add(stored);
            return 1;
        }

        @Override
        public List<InfrastructureSavedView> listByUserAndScope(String userId, String scope) {
            List<InfrastructureSavedView> hit = new ArrayList<InfrastructureSavedView>();
            for (InfrastructureSavedView row : rows) {
                if (row.getUserId().equals(userId) && row.getScope().equals(scope)) {
                    hit.add(row);
                }
            }
            Collections.sort(hit, (a, b) -> a.getName().compareTo(b.getName()));
            return hit;
        }

        @Override
        public int deleteByIdAndUser(Long id, String userId) {
            for (Iterator<InfrastructureSavedView> it = rows.iterator(); it.hasNext(); ) {
                InfrastructureSavedView row = it.next();
                if (row.getId().equals(id) && row.getUserId().equals(userId)) {
                    it.remove();
                    return 1;
                }
            }
            return 0;
        }

        /** 手工塞一行坏数据——正常路径写不出坏的 filter_json（编解码器保证）。 */
        void corrupt(String userId, String scope, String name, String brokenJson) {
            InfrastructureSavedView row = new InfrastructureSavedView();
            row.setId(nextId++);
            row.setUserId(userId);
            row.setScope(scope);
            row.setName(name);
            row.setFilterJson(brokenJson);
            rows.add(row);
        }
    }
}
