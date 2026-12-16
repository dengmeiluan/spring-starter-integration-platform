package io.github.dengmeiluan.infra.core;

import org.junit.platform.suite.api.SelectClasses;
import org.junit.platform.suite.api.Suite;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogException;
import io.github.dengmeiluan.infra.catalog.InfrastructureMatchMode;
import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceType;
import io.github.dengmeiluan.infra.catalog.InfrastructureStructureStatus;
import io.github.dengmeiluan.infra.dto.InfrastructureConnectionQuery;
import io.github.dengmeiluan.infra.dto.InfrastructureResourceQuery;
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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.TreeSet;
import io.github.dengmeiluan.infra.entity.InfrastructureUserRecent;
import io.github.dengmeiluan.infra.mapper.InfrastructureUserRecentMapper;
import java.time.LocalDateTime;

/**
 * SavedViewTests 域套件容器：成员为原有测试类，原样收录为静态嵌套类。
 * 容器经 @SelectClasses 显式选中嵌套成员，由 platform suite 引擎逐类执行；
 * 每个嵌套类由 surefire 按 *Test.class 模式独立发现、独立生命周期——
 * jupiter 与 vintage 各按自身注解执行，互不干扰。
 * @see InfrastructureSavedViewServiceTest
 * @see InfrastructureSavedViewCodecTest
 * @see InfrastructureUserRecentServiceTest
 */
@Suite
@SelectClasses({SavedViewTests.InfrastructureSavedViewServiceTest.class, SavedViewTests.InfrastructureSavedViewCodecTest.class, SavedViewTests.InfrastructureUserRecentServiceTest.class})
public final class SavedViewTests {
    private SavedViewTests() {
    }

    // ──── InfrastructureSavedViewServiceTest ────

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
    static class InfrastructureSavedViewServiceTest {

        private static final String CONNECTIONS = InfrastructureSavedViewCodec.SCOPE_CONNECTIONS;
        private static final String RESOURCE_LOCATOR =
                InfrastructureSavedViewCodec.SCOPE_RESOURCE_LOCATOR;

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
         * 两个域各配各的查询类型（域×类型一致性），按域分派调用。
         */
        @Test
        void everyScopeThatHasACodecIsAccepted() {
            login(7L);
            for (String scope : InfrastructureSavedViewCodec.supportedScopes()) {
                if (InfrastructureSavedViewCodec.SCOPE_RESOURCE_LOCATOR.equals(scope)) {
                    assertNotNull(service.saveResourceLocator(
                            scope, "视图-" + scope, resourceQueryOf("prod")),
                            "有编解码器的页面域被挡在门外：" + scope);
                } else {
                    assertNotNull(service.save(scope, "视图-" + scope, queryOf("prod")),
                            "有编解码器的页面域被挡在门外：" + scope);
                }
            }
        }

        /**
         * 🔴 域×类型一致性：连接查询对象存进资源域（或反向）必须被挡成 400。
         * 第二个域出现后同一个白名单背后有两套编解码器，错配的行读回时按另一套
         * 维度表解——维度名对不上，全部筛选静默丢失，「存了个视图打开什么也没有」。
         */
        @Test
        void mismatchedQueryTypeAndScopeIsRejectedBeforeTouchingTheDatabase() {
            login(7L);
            assertEquals(InfrastructureCatalogErrorCode.INVALID_REQUEST,
                    assertThrows(InfrastructureCatalogException.class, () -> service.save(
                            InfrastructureSavedViewCodec.SCOPE_RESOURCE_LOCATOR,
                            "错配", queryOf("prod"))).getErrorCode(),
                    "连接查询对象存进了资源域");
            assertEquals(InfrastructureCatalogErrorCode.INVALID_REQUEST,
                    assertThrows(InfrastructureCatalogException.class, () -> service.saveResourceLocator(
                            InfrastructureSavedViewCodec.SCOPE_CONNECTIONS,
                            "错配", resourceQueryOf("prod"))).getErrorCode(),
                    "资源查询对象存进了连接域");
            assertTrue(mapper.rows.isEmpty(), "错配调用不该写进任何行");
        }

        /**
         * 资源域视图走自己的编解码器与 URL 片段前缀：{@code #/resource-locator?}，
         * 不是连接域写死的 {@code #/connections?}。前端按片段前缀分派给
         * {@code parseLocatorQuery} 反解——前缀错了视图应用不出来。
         */
        @Test
        void resourceLocatorViewsCarryTheirOwnFragmentPrefix() {
            login(7L);
            InfrastructureSavedViewVO saved = service.saveResourceLocator(
                    InfrastructureSavedViewCodec.SCOPE_RESOURCE_LOCATOR,
                    "漂移排障", resourceQueryOf("prod"));

            assertEquals(InfrastructureSavedViewCodec.encodeResource(resourceQueryOf("prod")),
                    saved.getFilterJson(), "资源域落库字节必须出自 encodeResource");
            assertTrue(saved.getUrlFragment().startsWith("#/resource-locator?"),
                    "资源域片段前缀错了：" + saved.getUrlFragment());
            assertTrue(saved.getUrlFragment().contains("env=prod"),
                    "片段参数名应与前端 parseLocatorQuery 的键约定一致："
                            + saved.getUrlFragment());
        }

        /**
         * 封顶是<b>每人每域</b>，不是每人总量：连接域存满 100 不该挡住资源域——
         * 两个域是两份独立的筛选书签，互相挤占没有理由。
         */
        @Test
        void capsAreCountedPerScopeNotAcrossScopes() {
            login(7L);
            for (int i = 0; i < InfrastructureSavedViewService.MAX_VIEWS_PER_SCOPE; i++) {
                service.save(CONNECTIONS, "连接视图-" + i, queryOf("prod"));
            }
            assertNotNull(service.saveResourceLocator(
                    InfrastructureSavedViewCodec.SCOPE_RESOURCE_LOCATOR,
                    "第一个资源视图", resourceQueryOf("uat")),
                    "连接域撞上封顶连资源域也存不进了——封顶口径从每域变成了每人");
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

        private static InfrastructureResourceQuery resourceQueryOf(String environment) {
            InfrastructureResourceQuery query = new InfrastructureResourceQuery();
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


    // ──── InfrastructureSavedViewCodecTest ────

    /**
     * 常用视图的筛选条件编解码契约（Task 10）。
     *
     * <p><b>稳定序列化是这里的全部理由</b>：同一组筛选条件必须编码出<b>逐字节相同</b>的
     * JSON，否则「存为常用视图」两次会得到两条记录，分享出去的 URL 每次也不一样。
     * 稳定性靠三件事：维度按名排序、维度内的值排序去重、空维度整个省略。</p>
     *
     * <p><b>Java 8</b>：本模块 {@code <java.version>1.8</java.version>}，简报参考实现里的
     * {@code List.of} / {@code instanceof} 模式匹配 / {@code URLEncoder.encode(s, Charset)}
     * 均为 Java 9+ 语法，已按全局约束改写。</p>
     */
    static class InfrastructureSavedViewCodecTest {

        private InfrastructureConnectionQuery query() {
            InfrastructureConnectionQuery query = new InfrastructureConnectionQuery();
            query.setEnvironments(Arrays.asList("prod"));
            query.setProductTypes(Arrays.asList("MYSQL"));
            query.setKeyword("行情");
            return query;
        }

        // ------------------------------------------------------------ 简报锁定的契约

        @Test
        void encodingIsStableAcrossCallsSoTheSameViewIsNeverStoredTwice() {
            assertEquals(
                    InfrastructureSavedViewCodec.encode(query()),
                    InfrastructureSavedViewCodec.encode(query()));
        }

        @Test
        void encodingIsInsensitiveToFilterInsertionOrder() {
            InfrastructureConnectionQuery a = new InfrastructureConnectionQuery();
            a.setEnvironments(Arrays.asList("prod", "uat"));
            InfrastructureConnectionQuery b = new InfrastructureConnectionQuery();
            b.setEnvironments(Arrays.asList("uat", "prod"));

            assertEquals(InfrastructureSavedViewCodec.encode(a), InfrastructureSavedViewCodec.encode(b));
        }

        @Test
        void emptyFiltersAreOmittedRatherThanEncodedAsEmptyArrays() {
            String encoded = InfrastructureSavedViewCodec.encode(query());

            assertTrue(encoded.contains("environments"));
            assertTrue(!encoded.contains("accessModes"), "空维度不应出现在编码里：" + encoded);
        }

        @Test
        void roundTripPreservesEveryFilter() {
            InfrastructureConnectionQuery decoded =
                    InfrastructureSavedViewCodec.decode(InfrastructureSavedViewCodec.encode(query()));

            assertEquals(Arrays.asList("prod"), decoded.getEnvironments());
            assertEquals(Arrays.asList("MYSQL"), decoded.getProductTypes());
            assertEquals("行情", decoded.getKeyword());
        }

        @Test
        void urlFragmentIsShareableAndDecodesBack() {
            String fragment = InfrastructureSavedViewCodec.toUrlFragment(query());

            assertTrue(fragment.startsWith("#/connections?"), fragment);
            assertTrue(fragment.contains("environments=prod"), fragment);
            assertTrue(fragment.contains("keyword="), fragment);
        }

        @Test
        void paginationIsNotPartOfASavedViewBecauseItIsNotAFilter() {
            InfrastructureConnectionQuery query = query();
            query.setPageNum(7);
            query.setPageSize(100);

            assertTrue(!InfrastructureSavedViewCodec.encode(query).contains("pageNum"));
            assertTrue(!InfrastructureSavedViewCodec.encode(query).contains("pageSize"));
        }

        // ------------------------------------------------- 简报断言够不着的地方（补齐）

        /**
         * <b>键序断言必须显式，不能靠「调两次 encode 相等」推出来。</b>
         *
         * <p>{@code encodingIsStableAcrossCallsSoTheSameViewIsNeverStoredTwice} 在同一个
         * JVM 里连调两次 {@code encode}：即使把 {@code TreeMap} 换成 {@code HashMap}，
         * 同一组键的哈希顺序在一次运行内也是固定的，那条断言<b>照样绿</b>——它抓不到键序回归。
         * 真正有牙的是这一条：把编码出的键序列与它自己的升序副本比对。</p>
         *
         * <p>维度的<b>声明序</b>（regions, instances, namespaces...）刻意不是字典序，
         * 所以「按声明序输出」与「按字典序输出」是两个可区分的结果。</p>
         */
        @Test
        void encodedKeysAreInAscendingOrderNotDeclarationOrder() {
            InfrastructureConnectionQuery query = new InfrastructureConnectionQuery();
            query.setRegions(Arrays.asList("cn-shanghai"));
            query.setInstances(Arrays.asList("mysql-node-3"));
            query.setNamespaces(Arrays.asList("public"));
            query.setEnvironments(Arrays.asList("prod"));
            query.setKeyword("行情");

            List<String> keys = keysInOrder(InfrastructureSavedViewCodec.encode(query));
            List<String> ascending = new ArrayList<String>(new TreeSet<String>(keys));

            assertEquals(5, keys.size(), "应编出 4 个维度 + keyword");
            assertEquals(ascending, keys,
                    "编码的键序不是升序——同一组条件在不同 JVM/不同 Map 实现下会编出不同字节，"
                            + "「同一个视图存两次得到两条记录」的失效模式回来了：" + keys);
        }

        /**
         * <b>漏一个维度 = 存下来的视图与用户看到的列表不是同一个东西。</b>
         *
         * <p>这条守卫反射遍历 {@link InfrastructureConnectionQuery} 上所有 {@code List} 字段
         * （它们全部是可筛维度），要求编解码器逐个覆盖。硬编码一份清单的话，
         * 将来往 DTO 加一个筛选维度、忘了同步编解码器，这里照样绿，
         * 而用户会拿到一个「少筛一刀」的视图——静默且极难归因。</p>
         *
         * <p>简报的参考实现漏掉了 {@code exportFormats}，正是被这条抓出来的。</p>
         */
        @Test
        void everyFilterableDimensionOnTheQueryIsCoveredByTheCodec() {
            List<String> onQuery = new ArrayList<String>();
            for (Field field : InfrastructureConnectionQuery.class.getDeclaredFields()) {
                // 跳过覆盖率工具注入的合成静态字段（如 $jacocoData）
                if (field.isSynthetic() || Modifier.isStatic(field.getModifiers())) {
                    continue;
                }
                if (List.class.isAssignableFrom(field.getType())) {
                    onQuery.add(field.getName());
                }
            }

            assertEquals(new TreeSet<String>(onQuery),
                    new TreeSet<String>(InfrastructureSavedViewCodec.dimensionNames()),
                    "可筛维度与编解码器覆盖的维度不一致——差集里的维度存不进视图也读不回来");
        }

        /**
         * {@code exportFormats} 是<b>真筛选</b>：{@code InfrastructureConnectionServiceImpl:1209}
         * 用 {@code matchesAny(query.getExportFormats(), record.getAllowedExportFormats())} 收窄结果集。
         *
         * <p>它被排除在 facet 物化之外（{@code InfrastructureFacetValueRebuilder} 类注释：
         * 「把 ZIP 放进 suggest 候选是噪音」），但那条理由<b>不能搬到这里</b>——
         * 那说的是「要不要拿它当搜索候选」，这里说的是「用户已经筛了，要不要把它存下来」。
         * 漏了它，用户存下「只看能导出 ZIP 的连接」，再打开时看到的是全量。</p>
         */
        @Test
        void exportFormatsSurvivesTheRoundTripBecauseItNarrowsResultsToo() {
            InfrastructureConnectionQuery query = new InfrastructureConnectionQuery();
            query.setExportFormats(Arrays.asList("ZIP"));

            String encoded = InfrastructureSavedViewCodec.encode(query);
            assertTrue(encoded.contains("exportFormats"), "exportFormats 未被编码：" + encoded);
            assertEquals(Arrays.asList("ZIP"),
                    InfrastructureSavedViewCodec.decode(encoded).getExportFormats());
        }

        /**
         * 重复值与去重后的值筛出来的结果集完全相同（{@code matches} 是 {@code anyMatch}），
         * 因此它们必须编出同一份字节，否则同一个视图仍会被存成两条。
         */
        @Test
        void duplicateValuesEncodeIdenticallyToTheDeduplicatedFilter() {
            InfrastructureConnectionQuery duplicated = new InfrastructureConnectionQuery();
            duplicated.setEnvironments(Arrays.asList("prod", "prod", " prod "));
            InfrastructureConnectionQuery once = new InfrastructureConnectionQuery();
            once.setEnvironments(Arrays.asList("prod"));

            assertEquals(InfrastructureSavedViewCodec.encode(once),
                    InfrastructureSavedViewCodec.encode(duplicated));
        }

        /** null / 空白值不是筛选条件，编码里不该留下它们的位置。 */
        @Test
        void blankAndNullValuesAreDroppedRatherThanEncoded() {
            InfrastructureConnectionQuery query = new InfrastructureConnectionQuery();
            query.setEnvironments(Arrays.asList("prod", null, "   "));
            query.setKeyword("   ");

            String encoded = InfrastructureSavedViewCodec.encode(query);
            assertEquals("{\"environments\":[\"prod\"]}", encoded);
        }

        /**
         * <b>编解码器不做大小写归一，这是刻意的。</b>
         *
         * <p>{@code InfrastructureConnectionQueryNormalizer:124} 把 {@code healthStates} 归一到
         * <b>大写</b>（落库列 {@code health_state} 存的是大写四态，见 V8 的 CHECK），
         * 其余维度归一到小写。归一是 Normalizer 的职责，编解码器再插一手小写化，
         * 会把 {@code BLOCKED} 存成 {@code blocked}，下推时一条都匹配不上——
         * 「只看异常」的视图打开就是空的。</p>
         */
        @Test
        void healthStateCaseIsPreservedBecauseTheColumnStoresUppercase() {
            InfrastructureConnectionQuery query = new InfrastructureConnectionQuery();
            query.setHealthStates(Arrays.asList("BLOCKED", "DEGRADED"));

            InfrastructureConnectionQuery decoded =
                    InfrastructureSavedViewCodec.decode(InfrastructureSavedViewCodec.encode(query));

            assertEquals(Arrays.asList("BLOCKED", "DEGRADED"), decoded.getHealthStates(),
                    "健康状态被改了大小写——下推 health_state 会一条都匹配不上");
        }

        /**
         * 分享链接要能贴进 IM 与浏览器地址栏，中文关键词必须百分号编码。
         * 裸中文在多数 IM 里会被截断在第一个非 ASCII 字符处。
         */
        @Test
        void chineseKeywordIsPercentEncodedInTheFragment() {
            String fragment = InfrastructureSavedViewCodec.toUrlFragment(query());

            assertTrue(fragment.contains("keyword=%E8%A1%8C%E6%83%85"),
                    "中文关键词未做百分号编码：" + fragment);
            assertTrue(!fragment.contains("行情"), "分享片段里残留了未编码的中文：" + fragment);
        }

        /**
         * 排序<b>刻意</b>不进 filter_json，与分页同理：它不收窄结果集，只改变顺序。
         *
         * <p>这条断言真正守的是<b>向后兼容</b>：filter_json 一旦把排序也编进去，
         * 所有存量行的编码都会变——旧行解出来 sortBy 恒为默认值，重新编码却带上了排序键，
         * 「同一个视图两条记录」当场复现。将来若确实要记住排序，
         * 应该另加一列而不是动 filter_json 的字节。</p>
         */
        @Test
        void sortIsNotPartOfTheFilterJsonEitherSoStoredBytesStaySafeToCompare() {
            InfrastructureConnectionQuery query = query();
            query.setSortBy("verifiedAt");
            query.setSortOrder("desc");

            String encoded = InfrastructureSavedViewCodec.encode(query);
            assertTrue(!encoded.contains("sortBy"), encoded);
            assertTrue(!encoded.contains("sortOrder"), encoded);
            assertEquals(InfrastructureSavedViewCodec.encode(query()), encoded,
                    "改排序不该改变 filter_json 的字节");
        }

        /** 坏数据不该把「打开常用视图」变成 500；空/空白直接给一个空条件。 */
        @Test
        void decodingEmptyOrBlankJsonYieldsAnUnfilteredQuery() {
            assertTrue(InfrastructureSavedViewCodec.decode(null).getEnvironments().isEmpty());
            assertTrue(InfrastructureSavedViewCodec.decode("   ").getEnvironments().isEmpty());
        }

        /**
         * <b>实体进 HTTP 响应体的序列化实测</b>（本模块有手写值对象用无 {@code get} 前缀访问器，
         * Jackson 会把它们静默序列化成 {@code {}}）。{@code InfrastructureSavedView} 用
         * Lombok {@code @Data} 的标准 getter，这条断言把它锁住。
         *
         * <p>刻意不设两个时间字段：裸 {@code ObjectMapper} 未注册 JSR-310 模块，
         * 断言时间字段的形状等于断言宿主的 Jackson 配置，与本条要守的东西无关。</p>
         */
        @Test
        void savedViewEntitySerializesWithStandardGettersInsteadOfAnEmptyObject() throws Exception {
            InfrastructureSavedView view = new InfrastructureSavedView();
            view.setId(1L);
            view.setUserId("77");
            view.setScope(InfrastructureSavedViewCodec.SCOPE_CONNECTIONS);
            view.setName("生产异常");
            view.setFilterJson(InfrastructureSavedViewCodec.encode(query()));

            String json = new ObjectMapper().writeValueAsString(view);

            assertTrue(!"{}".equals(json), "实体被序列化成空对象——访问器不是标准 getter");
            for (String key : new String[] {"\"id\"", "\"userId\"", "\"scope\"", "\"name\"",
                    "\"filterJson\""}) {
                assertTrue(json.contains(key), "响应体缺字段 " + key + "：" + json);
            }
        }

        // ============================================================== 资源定位页域

        /**
         * 资源页域编解码契约（SavedView 扩 resource-locator）。与连接域同源的纪律：
         * 稳定字节（同义输入逐字节相同）；不同的两处：<b>排序要编</b>（资源域无存量行，
         * 且排序是跨页服务端语义，排障组合离开排序少一半信息——取舍差异见
         * {@code encodeResource} 注释）与 <b>decode 严格校验</b>（未知键拒/超限拒/
         * 非法值拒——第一天落库的字节全部出自 encodeResource，严校验不误伤存量）。
         */
        private InfrastructureResourceQuery resourceQuery() {
            InfrastructureResourceQuery query = new InfrastructureResourceQuery();
            query.setKeyword("订单库");
            query.setMatchMode(InfrastructureMatchMode.PREFIX);
            query.setParentPath("order_db");
            query.setEnvironments(Arrays.asList("prod"));
            query.setProductTypes(Arrays.asList(InfrastructureProductType.MYSQL));
            query.setResourceTypes(Arrays.asList(InfrastructureResourceType.TABLE));
            query.setStructureStatuses(Arrays.asList(InfrastructureStructureStatus.STRUCTURE_DRIFT));
            query.setLocationHealth(Arrays.asList("DEGRADED", "BLOCKED"));
            query.setSourceIds(Arrays.asList("source-mysql-1"));
            query.setSortBy("lastSeenAt");
            query.setSortOrder("desc");
            return query;
        }

        /** 每个资源维度的「一个已知合法值」，超限行为守卫用它填满 max+1 个。 */
        private static final Map<String, String> RESOURCE_LEGAL_SEED;
        static {
            Map<String, String> seed = new LinkedHashMap<String, String>();
            seed.put("environments", "prod");
            seed.put("productTypes", "MYSQL");
            seed.put("resourceTypes", "TABLE");
            seed.put("structureStatuses", "CONSISTENT");
            seed.put("locationHealth", "HEALTHY");
            seed.put("sourceIds", "src-1");
            RESOURCE_LEGAL_SEED = Collections.unmodifiableMap(seed);
        }

        @Test
        void resourceEncodingIsStableAndRoundTripsEveryFilter() {
            String encoded = InfrastructureSavedViewCodec.encodeResource(resourceQuery());
            assertEquals(encoded, InfrastructureSavedViewCodec.encodeResource(resourceQuery()),
                    "同组条件两次编码字节不同——「同一视图存两次得到两条记录」回来了");

            InfrastructureResourceQuery decoded =
                    InfrastructureSavedViewCodec.decodeResource(encoded);
            assertEquals("订单库", decoded.getKeyword());
            assertEquals(InfrastructureMatchMode.PREFIX, decoded.getMatchMode());
            assertEquals("order_db", decoded.getParentPath());
            assertEquals(Arrays.asList("prod"), decoded.getEnvironments());
            assertEquals(Arrays.asList(InfrastructureProductType.MYSQL), decoded.getProductTypes());
            assertEquals(Arrays.asList(InfrastructureResourceType.TABLE), decoded.getResourceTypes());
            assertEquals(Arrays.asList(InfrastructureStructureStatus.STRUCTURE_DRIFT),
                    decoded.getStructureStatuses());
            assertEquals(Arrays.asList("BLOCKED", "DEGRADED"), decoded.getLocationHealth(),
                    "decode 后维度内应升序（稳定编码的另一半）");
            assertEquals(Arrays.asList("source-mysql-1"), decoded.getSourceIds());
            assertEquals("lastSeenAt", decoded.getSortBy());
            assertEquals("desc", decoded.getSortOrder());
        }

        /** 同义输入编同字节：插入序乱/重复/空白项；CONTAINS 与无排序用 canonical 省略形态。 */
        @Test
        void resourceEncodingNormalizesSynonymsToIdenticalBytes() {
            InfrastructureResourceQuery a = resourceQuery();
            a.setLocationHealth(Arrays.asList("BLOCKED", "DEGRADED", "DEGRADED"));
            InfrastructureResourceQuery b = resourceQuery();
            b.setLocationHealth(Arrays.asList(" DEGRADED ", null, "BLOCKED", ""));

            assertEquals(InfrastructureSavedViewCodec.encodeResource(a),
                    InfrastructureSavedViewCodec.encodeResource(b),
                    "去重/trim/排序后同义的输入编出了不同字节");

            InfrastructureResourceQuery contains = new InfrastructureResourceQuery();
            contains.setKeyword("订单库");
            contains.setMatchMode(InfrastructureMatchMode.CONTAINS);
            InfrastructureResourceQuery noMode = new InfrastructureResourceQuery();
            noMode.setKeyword("订单库");
            assertEquals(InfrastructureSavedViewCodec.encodeResource(contains),
                    InfrastructureSavedViewCodec.encodeResource(noMode),
                    "CONTAINS 是 canonical 默认，显式写与省略必须同字节");
            assertTrue(!InfrastructureSavedViewCodec.encodeResource(contains).contains("matchMode"),
                    "CONTAINS 不该被编进 payload");
        }

        /**
         * 大小写<b>保留</b>：codec 不做大小写归一（连接域 healthStates 的同款纪律——
         * 归一是 normalizer 的职责，codec 再插一手小写化会让「只看异常」的视图静默变空；
         * 资源域 locationHealth 落库列同是大写四态）。{@code "degraded"} 与
         * {@code "DEGRADED"} 在编码侧是两个值，值域校验发生在 decode（只认大写 canonical）。
         */
        @Test
        void resourceEncodingPreservesCaseBecauseNormalizationIsTheNormalizersJob() {
            InfrastructureResourceQuery lower = new InfrastructureResourceQuery();
            lower.setLocationHealth(Arrays.asList("degraded"));
            InfrastructureResourceQuery upper = new InfrastructureResourceQuery();
            upper.setLocationHealth(Arrays.asList("DEGRADED"));

            assertTrue(!InfrastructureSavedViewCodec.encodeResource(lower)
                            .equals(InfrastructureSavedViewCodec.encodeResource(upper)),
                    "编码侧不该归一大小写——大小写不同的输入是两个值");
            assertThrows(IllegalArgumentException.class,
                    () -> InfrastructureSavedViewCodec.decodeResource(
                            InfrastructureSavedViewCodec.encodeResource(lower)),
                    "小写值能被 decode 回来——资源域 decode 只认大写 canonical 四态");
        }

        /** 分页与游标不编（资源域契约：同连接域）；排序<b>要</b>编（资源域差异）。 */
        @Test
        void resourceEncodingSkipsPagingButKeepsSort() {
            InfrastructureResourceQuery query = resourceQuery();
            query.setPageNum(7);
            query.setPageSize(50);
            query.setCursor("order_db.orders");

            String encoded = InfrastructureSavedViewCodec.encodeResource(query);
            for (String forbidden : new String[] {"pageNum", "pageSize", "cursor"}) {
                assertTrue(!encoded.contains(forbidden), forbidden + " 不该进资源域视图：" + encoded);
            }
            assertTrue(encoded.contains("\"sortBy\"") && encoded.contains("\"sortOrder\""),
                    "排序是资源域过滤面的一部分，必须编进 payload：" + encoded);

            // 无 sortBy 时 sortOrder 整个省略——方向离开键无意义
            InfrastructureResourceQuery unsorted = new InfrastructureResourceQuery();
            unsorted.setSortOrder("desc");
            assertEquals("{}", InfrastructureSavedViewCodec.encodeResource(unsorted),
                    "只有方向没有键的排序不该编出任何字节");
        }

        @Test
        void resourceDecodeRejectsUnknownKeys() {
            assertThrows(IllegalArgumentException.class,
                    () -> InfrastructureSavedViewCodec.decodeResource("{\"regions\":[\"x\"]}"),
                    "未知键（连接域维度混进资源域）被放过了");
            assertThrows(IllegalArgumentException.class,
                    () -> InfrastructureSavedViewCodec.decodeResource("{\"cursor\":\"x\"}"),
                    "分页游标不是筛选条件，不该能被 decode 回来");
            assertTrue(InfrastructureSavedViewCodec.decodeResource("{}").getEnvironments().isEmpty(),
                    "空对象应解出无条件查询");
            assertTrue(InfrastructureSavedViewCodec.decodeResource("  ").getEnvironments().isEmpty(),
                    "空白输入应解出无条件查询");
        }

        /** 超限拒：逐维度按 DTO 的 {@code @Size} 上限 +1 真撞，不靠反射读常量自说自话。 */
        @Test
        void resourceDecodeRejectsDimensionsBeyondTheDtoSizeCap() throws Exception {
            for (Map.Entry<String, jakarta.validation.constraints.Size> entry
                    : resourceSizeCaps().entrySet()) {
                String dimension = entry.getKey();
                int max = entry.getValue().max();
                String legalSeed = RESOURCE_LEGAL_SEED.get(dimension);
                assertNotNull(legalSeed, "新数组维度缺「已知合法值」种子，守卫需同步：" + dimension);
                List<String> tooMany = new ArrayList<String>();
                for (int i = 0; i <= max; i++) {
                    tooMany.add(legalSeed + "-" + i);
                }
                assertThrows(IllegalArgumentException.class,
                        () -> InfrastructureSavedViewCodec.decodeResource(
                                String.format("{\"%s\":[%s]}", dimension,
                                        quoted(tooMany))),
                        "维度 " + dimension + " 超过 @Size(max=" + max + ") 没被拒");
            }
        }

        @Test
        void resourceDecodeRejectsIllegalValuesAndOverlongScalars() {
            assertThrows(IllegalArgumentException.class,
                    () -> InfrastructureSavedViewCodec.decodeResource(
                            "{\"locationHealth\":[\"healthy\"]}"),
                    "位置健康四态只认大写 canonical（落库 health_state 同款），小写被放过");
            assertThrows(IllegalArgumentException.class,
                    () -> InfrastructureSavedViewCodec.decodeResource(
                            "{\"productTypes\":[\"NOT_A_PRODUCT\"]}"),
                    "枚举外的产品类型被放过");
            assertThrows(IllegalArgumentException.class,
                    () -> InfrastructureSavedViewCodec.decodeResource(
                            "{\"sortBy\":\"noSuchColumn\"}"),
                    "白名单外的排序键被放过（服务端 resourceOrderByOf 会静默忽略它，"
                            + "但存量字节只能出自 encodeResource，出现即手改库）");
            assertThrows(IllegalArgumentException.class,
                    () -> InfrastructureSavedViewCodec.decodeResource(
                            "{\"sortOrder\":\"desc\"}"),
                    "孤儿 sortOrder（没有 sortBy）被放过");
            assertThrows(IllegalArgumentException.class,
                    () -> InfrastructureSavedViewCodec.decodeResource(
                            "{\"keyword\":\"" + repeat('x', 129) + "\"}"),
                    "超长关键词被放过（DTO @Size(128) 的 decode 镜像）");
            assertThrows(IllegalArgumentException.class,
                    () -> InfrastructureSavedViewCodec.decodeResource(
                            "{\"environments\":\"prod\"}"),
                    "数组维度给了标量形态被放过");
            assertThrows(IllegalArgumentException.class,
                    () -> InfrastructureSavedViewCodec.decodeResource(
                            "{\"sourceIds\":[\"bad id!\"]}"),
                    "形状外的来源 id 被放过（与前端 parseLocatorQuery 的白名单同款约束）");
        }

        @Test
        void resourceUrlFragmentMatchesTheFrontendParserConventions() {
            String fragment = InfrastructureSavedViewCodec.resourceUrlFragment(resourceQuery());

            assertTrue(fragment.startsWith("#/resource-locator?"), fragment);
            // 参数名/值形态与前端 parseLocatorQuery 逐字对齐：env=prod（逗号连接多值）
            assertTrue(fragment.contains("env=prod"), fragment);
            assertTrue(fragment.contains("health=BLOCKED%2CDEGRADED"), fragment);
            assertTrue(fragment.contains("q="), fragment);
            assertTrue(fragment.contains("mode=PREFIX"), fragment);
            assertTrue(fragment.contains("parent=order_db"), fragment);
            assertTrue(fragment.contains("sort=lastSeenAt") && fragment.contains("dir=desc"),
                    fragment);
            // 反解走前端同一台解析器的对偶断言：fragment 再经 encodeResource 应同字节
            InfrastructureResourceQuery canonical = resourceQuery();
            assertEquals(InfrastructureSavedViewCodec.resourceUrlFragment(canonical),
                    InfrastructureSavedViewCodec.resourceUrlFragment(
                            InfrastructureSavedViewCodec.decodeResource(
                                    InfrastructureSavedViewCodec.encodeResource(canonical))),
                    "urlFragment 与 encode/decode 不共享 canonical 中间产物——两台编码器漂移了");
        }

        /**
         * 机械守卫（资源域版）：{@link InfrastructureResourceQuery} 上的全部 {@code List}
         * 字段必须被资源域编解码器逐个覆盖——漏一维 = 存下来的视图比用户看到的列表宽。
         * 超限守卫（{@link #resourceDecodeRejectsDimensionsBeyondTheDtoSizeCap}）依赖
         * 本条先把维度集合钉住。
         */
        @Test
        void everyArrayDimensionOnTheResourceQueryIsCoveredByTheCodec() {
            List<String> onQuery = new ArrayList<String>();
            for (Field field : InfrastructureResourceQuery.class.getDeclaredFields()) {
                if (field.isSynthetic() || Modifier.isStatic(field.getModifiers())) {
                    continue;
                }
                if (List.class.isAssignableFrom(field.getType())) {
                    onQuery.add(field.getName());
                }
            }
            assertEquals(new TreeSet<String>(onQuery),
                    new TreeSet<String>(InfrastructureSavedViewCodec.resourceDimensionNames()),
                    "资源页可筛维度与编解码器覆盖的维度不一致——差集里的维度存不进视图也读不回来");
        }

        /** 连接域不受资源域扩容的影响：维度表、编码字节、片段前缀各归各。 */
        @Test
        void theConnectionsDomainIsUntouchedByTheResourceDomain() {
            assertEquals(2, InfrastructureSavedViewCodec.supportedScopes().size(),
                    "白名单应恰为 connections + resource-locator："
                            + InfrastructureSavedViewCodec.supportedScopes());
            assertTrue(InfrastructureSavedViewCodec.resourceDimensionNames()
                            .containsAll(Arrays.asList("locationHealth", "sourceIds")),
                    "资源维度不在连接维度表里");
            assertTrue(!InfrastructureSavedViewCodec.dimensionNames().contains("locationHealth"),
                    "资源维度混进了连接维度表——连接域的存量字节语义被动了");
            assertEquals("{\"environments\":[\"prod\"],\"keyword\":\"行情\",\"productTypes\":[\"MYSQL\"]}",
                    InfrastructureSavedViewCodec.encode(query()),
                    "连接域编码字节随扩域变了——存量行的「同一视图两条记录」失效模式");
            assertTrue(InfrastructureSavedViewCodec.toUrlFragment(query())
                            .startsWith("#/connections?"),
                    "连接域片段前缀被动了");
        }

        // ------------------------------------------------------------------ 工具

        /** 资源 DTO 数组维度的 {@code @Size} 上限（反射读注解，不抄常量）。 */
        private static Map<String, jakarta.validation.constraints.Size> resourceSizeCaps() {
            Map<String, jakarta.validation.constraints.Size> caps =
                    new LinkedHashMap<String, jakarta.validation.constraints.Size>();
            for (Field field : InfrastructureResourceQuery.class.getDeclaredFields()) {
                if (field.isSynthetic() || Modifier.isStatic(field.getModifiers())) {
                    continue;
                }
                if (List.class.isAssignableFrom(field.getType())) {
                    jakarta.validation.constraints.Size size =
                            field.getAnnotation(jakarta.validation.constraints.Size.class);
                    assertNotNull(size, "资源数组维度缺 @Size：" + field.getName());
                    caps.put(field.getName(), size);
                }
            }
            return caps;
        }

        /** ["a","b"] 形态的 JSON 数组字面量（值不含引号/反斜杠，输入受控）。 */
        private static String quoted(List<String> values) {
            StringBuilder json = new StringBuilder();
            for (String value : values) {
                if (json.length() > 0) {
                    json.append(',');
                }
                json.append('"').append(value).append('"');
            }
            return json.toString();
        }

        /** Java 8 无 {@code String.repeat}。 */
        private static String repeat(char c, int times) {
            StringBuilder sb = new StringBuilder(times);
            for (int i = 0; i < times; i++) {
                sb.append(c);
            }
            return sb.toString();
        }

        /** 按出现顺序取出 JSON 顶层对象的键——只用于键序断言，输入是本类自己编出来的。 */
        private List<String> keysInOrder(String json) {
            List<String> keys = new ArrayList<String>();
            int depth = 0;
            boolean inString = false;
            StringBuilder current = new StringBuilder();
            boolean expectingKey = false;
            for (int i = 0; i < json.length(); i++) {
                char c = json.charAt(i);
                if (inString) {
                    if (c == '"') {
                        inString = false;
                        if (expectingKey && depth == 1) {
                            keys.add(current.toString());
                        }
                        current.setLength(0);
                    } else {
                        current.append(c);
                    }
                    continue;
                }
                if (c == '"') {
                    inString = true;
                    expectingKey = depth == 1 && isKeyPosition(json, i);
                } else if (c == '{' || c == '[') {
                    depth++;
                } else if (c == '}' || c == ']') {
                    depth--;
                }
            }
            return keys;
        }

        /** 顶层对象里，前一个非空白字符是 '{' 或 ',' 的字符串即键。 */
        private boolean isKeyPosition(String json, int quoteIndex) {
            for (int i = quoteIndex - 1; i >= 0; i--) {
                char c = json.charAt(i);
                if (Character.isWhitespace(c)) {
                    continue;
                }
                return c == '{' || c == ',';
            }
            return false;
        }
    }


    // ──── InfrastructureUserRecentServiceTest ────

    /**
     * 「最近使用」的排序契约与用户态读写契约（Task 9）。
     *
     * <p>排序部分是简报锁死的契约（4 个用例逐字保留语义，仅把 Java 9 的
     * {@code List.of} 改成 {@code Collections.unmodifiableList(Arrays.asList(...))}
     * ——后者更严：真在入参上原地排序会抛 UnsupportedOperationException 而不是靠事后比对）。</p>
     *
     * <p>其余部分锁的是简报未定义、由本任务判断的三件事，每一件都影响体验或安全：</p>
     * <ul>
     *   <li><b>用户维度隔离</b>：身份只能来自 {@code InfrastructureSecurityContext}，
     *       且必须是**不可变的数字 id** 而不是可改名的 username——用户改名后
     *       「最近使用」会跟着名字走，改名后名字被复用则等于把 A 的历史交给 B。</li>
     *   <li><b>读侧权限按 object_type 下推</b>：「用过」不是权限。权限可以被回收，
     *       上个月有权用过的连接，今天无权就不该出现在候选里。口径与 Task 8c 完全一致。</li>
     *   <li><b>写入失败降级</b>：写「最近使用」发生在用户的主操作（复制连接串、
     *       验证连通）之后，绝不能把主操作拖挂——这是 Task 6 那条「一条坏数据放大成
     *       整体故障」的同款约束。</li>
     * </ul>
     *
     * <p>Java 8：无 {@code Set.of} / {@code List.of} / {@code var}。</p>
     */
    static class InfrastructureUserRecentServiceTest {

        private static final String CONNECTION_VIEW = "infra:connection:view";
        private static final String LOCATOR_VIEW = "infra:resource-locator:view";

        /** count 用包装类型：半成品行（计数为 null）是本类要覆盖的一种真实入参。 */
        private InfrastructureUserRecent recent(String key, LocalDateTime usedAt, Long count) {
            InfrastructureUserRecent row = new InfrastructureUserRecent();
            row.setObjectKey(key);
            row.setLastUsedAt(usedAt);
            row.setUseCount(count);
            return row;
        }

        private static List<InfrastructureUserRecent> frozen(InfrastructureUserRecent... rows) {
            return Collections.unmodifiableList(Arrays.asList(rows));
        }

        // ---------------------------------------------------------------- 排序契约

        @Test
        void mostRecentFirst() {
            LocalDateTime base = LocalDateTime.of(2026, 8, 25, 10, 0, 0);
            List<InfrastructureUserRecent> ranked = InfrastructureUserRecentService.rank(frozen(
                    recent("old", base.minusHours(2), 99L),
                    recent("new", base, 1L)));

            assertEquals("new", ranked.get(0).getObjectKey());
        }

        @Test
        void sameInstantFallsBackToUseCount() {
            LocalDateTime base = LocalDateTime.of(2026, 8, 25, 10, 0, 0);
            List<InfrastructureUserRecent> ranked = InfrastructureUserRecentService.rank(frozen(
                    recent("rare", base, 1L),
                    recent("frequent", base, 20L)));

            assertEquals("frequent", ranked.get(0).getObjectKey());
        }

        @Test
        void recentLimitIsEightBecauseThePaletteEmptyStateShowsThreeSections() {
            assertEquals(8, InfrastructureUserRecentService.RECENT_LIMIT);
        }

        @Test
        void rankingNeverMutatesTheInputList() {
            LocalDateTime base = LocalDateTime.of(2026, 8, 25, 10, 0, 0);
            List<InfrastructureUserRecent> input = frozen(
                    recent("a", base.minusMinutes(1), 1L),
                    recent("b", base, 1L));

            InfrastructureUserRecentService.rank(input);

            assertEquals("a", input.get(0).getObjectKey());
        }

        /**
         * 半成品行（时间或计数为 null）不得让整份候选列表崩掉。
         * 这不是假想场景：本测试上面每个 {@code recent(...)} 造的行 id/userId/objectType 就是 null，
         * 而 {@code Comparator.comparing(...).reverseOrder()} 遇 null 直接 NPE。
         */
        @Test
        void rankingToleratesNullListNullRowsAndNullFields() {
            assertTrue(InfrastructureUserRecentService.rank(null).isEmpty());

            LocalDateTime base = LocalDateTime.of(2026, 8, 25, 10, 0, 0);
            List<InfrastructureUserRecent> mixed = new ArrayList<InfrastructureUserRecent>();
            mixed.add(null);
            mixed.add(recent("no-time", null, 5L));
            mixed.add(recent("no-count", base, null));
            mixed.add(recent("good", base.plusMinutes(1), 1L));

            List<InfrastructureUserRecent> ranked = InfrastructureUserRecentService.rank(mixed);
            assertEquals(3, ranked.size(), "null 行应被丢弃，其余三行都要留下");
            assertEquals("good", ranked.get(0).getObjectKey(), "有时间的最新行应排最前");
            assertEquals("no-time", ranked.get(2).getObjectKey(), "时间缺失的行排到末尾而不是抛异常");
        }

        // ------------------------------------------------------- 产品判断：窗口与上限

        /**
         * 「最近」的时间窗与保留条数都必须是显式常量，且保留量必须**大于**展示量。
         * 若两者相等，一阵一次性的点击就会把每天在用的对象整行删掉（不只是挤出前 8 位），
         * {@code use_count} 这个平局判据也随之归零重来。
         */
        @Test
        void retentionCapIsLargerThanTheDisplayLimitSoBurstsDoNotEraseDailyDrivers() {
            assertEquals(30, InfrastructureUserRecentService.RECENT_WINDOW_DAYS);
            assertEquals(50, InfrastructureUserRecentService.RETENTION_ROWS_PER_USER);
            assertTrue(InfrastructureUserRecentService.RETENTION_ROWS_PER_USER
                            > InfrastructureUserRecentService.RECENT_LIMIT,
                    "保留条数必须大于展示条数，否则一次性访问会整行清掉常用对象");
        }

        // -------------------------------------------------------------- 写入侧契约

        @Test
        void recordKeysHistoryOnTheImmutableUserIdNotTheRenameableUsername() {
            RecordingMapper mapper = new RecordingMapper();
            InfrastructureUserRecentService service = service(mapper, user(77L, "deng", CONNECTION_VIEW));

            assertTrue(service.record("CONNECTION", "conn-1"));

            assertEquals("77", mapper.touchedUserId,
                    "身份必须取不可变的数字 id：username 可改名，改名后历史跟着名字走，"
                            + "名字被复用则等于把上一个人的历史交给下一个人");
            assertEquals("CONNECTION", mapper.touchedObjectType);
            assertEquals("conn-1", mapper.touchedObjectKey);
            assertEquals(1, mapper.touchCalls);
        }

        /** 每次写入顺带按用户裁一次尾，无需调度器；表的行数因此对每个用户有界。 */
        @Test
        void recordPrunesToTheRetentionCapOnTheSameCall() {
            RecordingMapper mapper = new RecordingMapper();
            InfrastructureUserRecentService service = service(mapper, user(77L, "deng", CONNECTION_VIEW));

            service.record("CONNECTION", "conn-1");

            assertEquals(1, mapper.pruneCalls, "写入后必须裁尾，否则表按用户无界增长");
            assertEquals("77", mapper.prunedUserId, "裁尾必须限定在本用户内");
            assertEquals(InfrastructureUserRecentService.RETENTION_ROWS_PER_USER, mapper.prunedKeep);
        }

        /**
         * 未登录 / 宿主没给数字 id → 不写。
         * 退化到 username 会造出「id 为 5 的用户」与「名字叫 5 的用户」共用一份历史的可能；
         * 用户态数据宁可不记，不可记到别人头上。
         */
        @Test
        void recordSkipsWhenThereIsNoStableIdentityInsteadOfInventingOne() {
            RecordingMapper mapper = new RecordingMapper();

            assertFalse(service(mapper, (InfraUser) null).record("CONNECTION", "conn-1"));
            assertFalse(service(mapper, user(null, "deng", CONNECTION_VIEW)).record("CONNECTION", "conn-1"));

            assertEquals(0, mapper.touchCalls, "无稳定身份时不得产生任何写入");
        }

        /** 未登记的 object_type 在 Java 侧就挡住，不去撞 DB 的 CHECK 约束。 */
        @Test
        void recordRejectsUnknownObjectTypesAndBlankKeysWithoutTouchingTheDatabase() {
            RecordingMapper mapper = new RecordingMapper();
            InfrastructureUserRecentService service = service(mapper, user(77L, "deng", CONNECTION_VIEW));

            assertFalse(service.record("SOMETHING_ELSE", "x"));
            assertFalse(service.record(null, "x"));
            assertFalse(service.record("CONNECTION", null));
            assertFalse(service.record("CONNECTION", "   "));

            assertEquals(0, mapper.touchCalls);
        }

        /**
         * 写「最近使用」发生在主操作之后，**主操作绝不能因它失败**。
         * 这是 Task 6 那条「一条坏数据放大成整体故障」的同款约束：用户点「复制连接串」，
         * 串已经给出去了，历史没记上是可接受的损失；抛出去让整个请求 500 不是。
         */
        @Test
        void recordDegradesToFalseWhenTheDatabaseFailsSoTheUserActionSurvives() {
            ExplodingMapper mapper = new ExplodingMapper();
            InfrastructureUserRecentService service = service(mapper, user(77L, "deng", CONNECTION_VIEW));

            assertFalse(service.record("CONNECTION", "conn-1"),
                    "写入失败必须返回 false 而不是把异常抛给主操作");
        }

        /** 裁尾失败同样不能把已经成功的 touch 变成失败——裁尾是维护，不是用户可见语义。 */
        @Test
        void recordStillReportsSuccessWhenOnlyThePruneFails() {
            RecordingMapper mapper = new RecordingMapper();
            mapper.pruneBlowsUp = true;
            InfrastructureUserRecentService service = service(mapper, user(77L, "deng", CONNECTION_VIEW));

            assertTrue(service.record("CONNECTION", "conn-1"));
            assertEquals(1, mapper.touchCalls);
        }

        // -------------------------------------------------------------- 读取侧契约

        /**
         * 读侧的授权裁剪必须真的下推到 SQL——只看返回值看不出裁剪有没有发生
         * （mapper 返回什么由替身决定）。断言 mapper 收到的 objectTypes 参数本身。
         */
        @Test
        void listPushesThePermissionTrimmedObjectTypesIntoSql() {
            RecordingMapper mapper = new RecordingMapper();

            service(mapper, user(77L, "deng", CONNECTION_VIEW)).listRecent();
            assertEquals(Arrays.asList("CONNECTION"), mapper.listedObjectTypes,
                    "只有连接查看权 → 只能读回连接");

            mapper.reset();
            service(mapper, user(77L, "deng", LOCATOR_VIEW)).listRecent();
            // 2026-11-21 R166 随迁：RESOURCE 放行（V19 行级判据）+ SOURCE 活桥扩列后，
            // 资源定位权可读回三组；行级判据的执行在统一检索侧，本读侧只按类型门下推。
            assertEquals(Arrays.asList("RESOURCE", "PLATFORM_LINK", "SOURCE"),
                    mapper.listedObjectTypes,
                    "只有资源定位权 → 资源/平台链接/来源三组（RESOURCE 已于 R166 放行）");

            mapper.reset();
            service(mapper, user(77L, "deng", CONNECTION_VIEW, LOCATOR_VIEW)).listRecent();
            assertEquals(Arrays.asList("CONNECTION", "RESOURCE", "PLATFORM_LINK", "SOURCE"),
                    mapper.listedObjectTypes,
                    "两权齐备 → 四类都能读回，且顺序与统一搜索分组同序");
        }

        /**
         * 「上个月用过」不构成今天的读取权限。权限全无（含未登录）时短路，连库都不查——
         * 空白名单会生成 {@code in ()} 的非法 SQL，且 fail-closed 本就是正确语义。
         */
        @Test
        void listIsFailClosedAndDoesNotTouchTheDatabaseWithoutPermissions() {
            RecordingMapper mapper = new RecordingMapper();

            assertTrue(service(mapper, user(77L, "deng")).listRecent().isEmpty());
            assertTrue(service(mapper, (InfraUser) null).listRecent().isEmpty());

            assertEquals(0, mapper.listCalls, "无可读类型时不得查库");
        }

        /** 无稳定身份时同样不查库：拿 null 当 user_id 会把所有匿名访问搅在一行。 */
        @Test
        void listDoesNotQueryWithoutAStableIdentity() {
            RecordingMapper mapper = new RecordingMapper();

            assertTrue(service(mapper, user(null, "deng", CONNECTION_VIEW)).listRecent().isEmpty());

            assertEquals(0, mapper.listCalls);
        }

        /**
         * 时间窗必须作为 {@code since} 下推：不下推的话，一个半年没登录的用户打开面板
         * 会看到一屏半年前的东西挂在「最近使用」下面，那是错的标题而不只是旧数据。
         */
        @Test
        void listPushesTheRecencyWindowAndTheDisplayLimitIntoSql() {
            RecordingMapper mapper = new RecordingMapper();
            LocalDateTime before = LocalDateTime.now();

            service(mapper, user(77L, "deng", CONNECTION_VIEW)).listRecent();

            LocalDateTime after = LocalDateTime.now();

            assertNotNull(mapper.listedSince, "时间窗未下推——「最近」失去了边界");
            assertEquals("77", mapper.listedUserId, "读取必须按用户隔离");
            assertEquals(InfrastructureUserRecentService.RECENT_LIMIT, mapper.listedLimit);
            // 断言必须同时夹住「下界」和「上界」：since = 服务内部 now()-30d，而服务内部 now()
            // 落在 [before, after] 之间。旧写法只拿 before 做单边比较，等于要求
            // 「since 不得晚于 before-30d」—— 只要服务内部的 now() 比 before 晚一纳秒就不成立，
            // 它此前能绿纯靠 Windows 时钟 1ms 粒度的巧合（同一毫秒内两次 now() 相等）。
            // 2026-11-13 这条以「偶发红」暴露出来：不是功能回归，是断言本身写错了边界。
            assertFalse(mapper.listedSince.isBefore(before.minusDays(
                            InfrastructureUserRecentService.RECENT_WINDOW_DAYS)),
                    "下推的 since 不得早于 before-30d，否则窗口比声明的更宽");
            assertFalse(mapper.listedSince.isAfter(after.minusDays(
                            InfrastructureUserRecentService.RECENT_WINDOW_DAYS)),
                    "下推的 since 不得晚于 after-30d，否则窗口比声明的更窄");
        }

        /** 读回的行仍要过一遍 rank：SQL 的 ORDER BY 与 Java 的排序契约是同一份语义的两处落点。 */
        @Test
        void listRanksWhatComesBackAndCapsItAtTheDisplayLimit() {
            RecordingMapper mapper = new RecordingMapper();
            LocalDateTime base = LocalDateTime.of(2026, 8, 25, 10, 0, 0);
            for (int index = 0; index < 12; index++) {
                // 故意按「最旧在前」的反序喂进来：mapper 排序失效时 rank 仍要兜住
                mapper.listResult.add(recent("k" + index, base.plusMinutes(index), 1L));
            }

            List<InfrastructureUserRecent> shown =
                    service(mapper, user(77L, "deng", CONNECTION_VIEW)).listRecent();

            assertEquals(InfrastructureUserRecentService.RECENT_LIMIT, shown.size());
            assertEquals("k11", shown.get(0).getObjectKey(), "最新的一条必须在最前");
            assertEquals("k4", shown.get(7).getObjectKey(), "只保留最新的 8 条");
        }

        /** mapper 返回 null 视同无历史：命令面板的空态与「一条都没有」是同一个界面。 */
        @Test
        void listTreatsNullMapperResultAsNoHistory() {
            RecordingMapper mapper = new RecordingMapper();
            mapper.listResult = null;

            assertTrue(service(mapper, user(77L, "deng", CONNECTION_VIEW)).listRecent().isEmpty());
        }

        /** 读取失败也降级为空态，不把命令面板打开这件事变成一个错误弹窗。 */
        @Test
        void listDegradesToEmptyWhenTheDatabaseFails() {
            InfrastructureUserRecentService service =
                    service(new ExplodingMapper(), user(77L, "deng", CONNECTION_VIEW));

            assertTrue(service.listRecent().isEmpty());
        }

        // ------------------------------------------------------------------ 守卫

        /**
         * 可记录的类型集合必须与 V12 迁移里 CHECK 约束的取值域逐字一致。
         * 两处分叉的后果是运行时才发现的 CHECK 违例（Java 侧放行、DB 侧拒收）。
         */
        @Test
        void recordableTypesMatchTheCheckConstraintValueDomain() {
            Set<String> expected = new HashSet<String>(
                    Arrays.asList("CONNECTION", "RESOURCE", "PLATFORM_LINK"));
            assertEquals(expected, InfrastructureUserRecentService.recordableObjectTypes());
            assertFalse(InfrastructureUserRecentService.recordableObjectTypes().contains(null),
                    "白名单必须容忍 null 查询（HashSet 而非 Set.of，见模块惯例）");
        }

        /**
         * entity 走 Lombok {@code @Data}，标准 getter 齐备 —— 本模块有手写值对象用无 {@code get}
         * 前缀访问器，那类型进 HTTP 响应体会被 Jackson **静默序列化成 {@code {}}**（不报错，
         * 前端拿到空壳）。本任务暂无端点，但这条实测把该陷阱挡在落盘时而不是上线后。
         *
         * <p>顺带记下：{@code id} / {@code userId} 是内部标识，将来加端点必须映射 VO，
         * 不得直出 entity（口径同 Task 8c 的 {@code toVos} 只搬 7 个字段）。</p>
         */
        @Test
        void entitySerializesWithStandardGettersInsteadOfAnEmptyObject() throws Exception {
            InfrastructureUserRecent row = recent("conn-1", LocalDateTime.of(2026, 8, 25, 10, 0), 3L);
            row.setObjectType("CONNECTION");
            row.setUserId("77");

            // 用与运行时同款的 ObjectMapper（Boot 2.7 的 Jackson 不再默认注册 JSR-310 到裸 new ObjectMapper，
            // 而 Spring 注入的那个带 JavaTimeModule）。裸 new 会让这条「序列化键集合」断言假红。
            String json = new ObjectMapper()
                    .registerModule(new com.fasterxml.jackson.datatype.jsr310.JavaTimeModule())
                    .writeValueAsString(row);

            assertFalse("{}".equals(json), "entity 被序列化成空壳——访问器不是标准 getter");
            assertTrue(json.contains("\"objectKey\":\"conn-1\""), "objectKey 未出现在 JSON 里：" + json);
            assertTrue(json.contains("\"objectType\":\"CONNECTION\""), "objectType 未出现：" + json);
            assertTrue(json.contains("\"useCount\":3"), "useCount 未出现：" + json);
        }

        // ------------------------------------------------------------------ 替身

        private InfrastructureUserRecentService service(InfrastructureUserRecentMapper mapper,
                                                        InfraUser user) {
            return new InfrastructureUserRecentService(mapper, new FixedSecurityContext(user));
        }

        private InfraUser user(Long id, String username, String... permissions) {
            return new InfraUser(id, username,
                    new HashSet<String>(Arrays.asList(permissions)));
        }

        private static final class FixedSecurityContext implements InfrastructureSecurityContext {
            private final InfraUser user;

            FixedSecurityContext(InfraUser user) {
                this.user = user;
            }

            @Override
            public InfraUser currentUser() {
                return user;
            }

            @Override
            public InfraUser authenticateToken(String token) {
                throw new UnsupportedOperationException();
            }
        }

        /** 记录 mapper 实际收到的参数——授权与窗口是否真的下推只能从这里看出来。 */
        private static final class RecordingMapper implements InfrastructureUserRecentMapper {
            int touchCalls;
            String touchedUserId;
            String touchedObjectType;
            String touchedObjectKey;

            int pruneCalls;
            String prunedUserId;
            int prunedKeep = -1;
            boolean pruneBlowsUp;

            int listCalls;
            String listedUserId;
            List<String> listedObjectTypes;
            LocalDateTime listedSince;
            int listedLimit = -1;
            List<InfrastructureUserRecent> listResult = new ArrayList<InfrastructureUserRecent>();

            void reset() {
                listCalls = 0;
                listedObjectTypes = null;
                listedSince = null;
                listedLimit = -1;
            }

            @Override
            public int touch(String userId, String objectType, String objectKey) {
                touchCalls++;
                touchedUserId = userId;
                touchedObjectType = objectType;
                touchedObjectKey = objectKey;
                return 1;
            }

            @Override
            public int prune(String userId, int keep) {
                pruneCalls++;
                prunedUserId = userId;
                prunedKeep = keep;
                if (pruneBlowsUp) {
                    throw new IllegalStateException("prune failed");
                }
                return 0;
            }

            @Override
            public List<InfrastructureUserRecent> listRecent(String userId, List<String> objectTypes,
                                                             LocalDateTime since, int limit) {
                listCalls++;
                listedUserId = userId;
                listedObjectTypes = objectTypes;
                listedSince = since;
                listedLimit = limit;
                return listResult;
            }
        }

        /** 模拟数据源不可用：三条路径都炸。 */
        private static final class ExplodingMapper implements InfrastructureUserRecentMapper {
            @Override
            public int touch(String userId, String objectType, String objectKey) {
                throw new IllegalStateException("connection pool exhausted");
            }

            @Override
            public int prune(String userId, int keep) {
                throw new IllegalStateException("connection pool exhausted");
            }

            @Override
            public List<InfrastructureUserRecent> listRecent(String userId, List<String> objectTypes,
                                                             LocalDateTime since, int limit) {
                throw new IllegalStateException("connection pool exhausted");
            }
        }
    }

}
