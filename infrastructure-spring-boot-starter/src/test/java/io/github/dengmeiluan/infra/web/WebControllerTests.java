package io.github.dengmeiluan.infra.web;

import org.junit.platform.suite.api.SelectClasses;
import org.junit.platform.suite.api.Suite;

import io.github.dengmeiluan.infra.common.Result;
import io.github.dengmeiluan.infra.core.InfrastructureSavedViewCodec;
import io.github.dengmeiluan.infra.core.InfrastructureSavedViewService;
import io.github.dengmeiluan.infra.dto.InfrastructureConnectionQuery;
import io.github.dengmeiluan.infra.dto.InfrastructureResourceQuery;
import io.github.dengmeiluan.infra.entity.InfrastructureSavedView;
import io.github.dengmeiluan.infra.mapper.InfrastructureSavedViewMapper;
import io.github.dengmeiluan.infra.spi.InfraUser;
import io.github.dengmeiluan.infra.spi.InfrastructureSecurityContext;
import io.github.dengmeiluan.infra.vo.InfrastructureSavedViewVO;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import java.lang.annotation.Annotation;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.TreeSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogException;
import io.github.dengmeiluan.infra.common.BizException;
import io.github.dengmeiluan.infra.spi.InfrastructureAuditEnrichment;
import io.github.dengmeiluan.infra.vo.InfrastructureErrorVO;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.validation.BeanPropertyBindingResult;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import io.github.dengmeiluan.infra.catalog.InfrastructureAuditDigestService;
import io.github.dengmeiluan.infra.configcenter.ConfigContentSearchResult;
import io.github.dengmeiluan.infra.configcenter.InfrastructureConfigCenterService;
import io.github.dengmeiluan.infra.core.InfrastructureConfigPublishAuditService;
import io.github.dengmeiluan.infra.configcenter.InfrastructureConfigListenersVO;
import io.github.dengmeiluan.infra.configcenter.InfrastructureConfigPublishResult;
import io.github.dengmeiluan.infra.dto.InfrastructureConfigPublishRequest;
import io.github.dengmeiluan.infra.model.NacosConfigListenerItem;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigContentVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigDiffVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigHistoryContentVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigHistoryVO;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpHeaders;
import jakarta.servlet.http.HttpServletRequest;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import io.github.dengmeiluan.infra.core.InfrastructureUserRecentService;
import io.github.dengmeiluan.infra.core.InfrastructureResourceLocatorService;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceScanScheduler;
import io.github.dengmeiluan.infra.common.PageResult;
import io.github.dengmeiluan.infra.dto.InfrastructureResourceQuery;
import io.github.dengmeiluan.infra.vo.InfrastructureAdoptionAuditVO;
import io.github.dengmeiluan.infra.vo.InfrastructureInstanceTypeMatrixVO;

/**
 * WebControllerTests 域套件容器：成员为原有测试类，原样收录为静态嵌套类。
 * 容器经 @SelectClasses 显式选中嵌套成员，由 platform suite 引擎逐类执行；
 * 每个嵌套类由 surefire 按 *Test.class 模式独立发现、独立生命周期——
 * jupiter 与 vintage 各按自身注解执行，互不干扰。
 * @see InfrastructureSavedViewControllerTest
 * @see InfrastructureExceptionHandlerTest
 * @see InfrastructureConfigCenterControllerTest
 * @see InfrastructureResourceLocatorAnalyticsControllerTest
 * @see WebContractsTest
 */
@Suite
@SelectClasses({WebControllerTests.InfrastructureSavedViewControllerTest.class, WebControllerTests.InfrastructureExceptionHandlerTest.class, WebControllerTests.InfrastructureConfigCenterControllerTest.class, WebControllerTests.InfrastructureResourceLocatorAnalyticsControllerTest.class, WebControllerTests.WebContractsTest.class})
public final class WebControllerTests {
    private WebControllerTests() {
    }

    // ──── InfrastructureSavedViewControllerTest ────

    /**
     * 「常用视图」端点（Task 10 接通）。本类守的是<b>权限坐标</b>与<b>身份来路</b>，
     * 都是 grep 看不出、代码走查容易漏、出事就是信息泄露的那一类。
     *
     * <p>本仓库没有 MockMvc 设施（全模块零 {@code MockMvc} 引用），
     * 故与既有 {@code InfrastructurePlatformLinkControllerAuditTest} 同款：
     * 注解层用反射断言，行为层直接调方法。</p>
     */
    static class InfrastructureSavedViewControllerTest {

        private static final String CONNECTIONS = InfrastructureSavedViewCodec.SCOPE_CONNECTIONS;
        private static final String RESOURCE_LOCATOR =
                InfrastructureSavedViewCodec.SCOPE_RESOURCE_LOCATOR;

        /** 全部 handler 的方法名，用反射逐个核，不硬编码注解值。 */
        private static final String[] HANDLERS =
                {"list", "save", "saveResourceLocator", "delete"};

        private final FakeMapper mapper = new FakeMapper();
        private final MutableSecurityContext security = new MutableSecurityContext();
        private final InfrastructureSavedViewController controller =
                new InfrastructureSavedViewController(
                        new InfrastructureSavedViewService(mapper, security));

        // ------------------------------------------------------------ 权限坐标

        /**
         * 🔴 <b>本域最重要的一条守卫（按域分权版）</b>：两个保存端点的权限串必须与
         * 「视图被套用时真正取数的那个端点」<b>逐字相同</b>——
         * {@code save}（连接域）对 {@code InfrastructureConnectionController.list}，
         * {@code saveResourceLocator}（资源域）对
         * {@code InfrastructureResourceLocatorController.searchByPost}。
         *
         * <p>为什么这条耦合是「权限被回收时会不会越权」的全部答案：两个列表端点都
         * 没有行级授权，「权限被回收」各只有一种形态——丢掉各自的 view 权限。
         * 两处一致，则「能存的人一定能看，不能看的人一定存不了」在各自域内成立；
         * 两处一旦漂移，立刻出现一类用户能枚举另一类东西（Task 7 记过的同款失效模式）。</p>
         *
         * <p>权限串从两个数据端点<b>反射读出来</b>而不是抄字面量：抄的话，
         * 那边改了这边照样绿。</p>
         */
        @Test
        void everySaveEndpointRequiresExactlyTheAuthorityThatGuardsTheDataTheViewNarrows()
                throws Exception {
            String connectionAuthority = preAuthorizeOf(
                    InfrastructureConnectionController.class.getMethod(
                            "list", InfrastructureConnectionQuery.class));
            assertTrue(connectionAuthority.contains("infra:connection:view"),
                    "连接列表端点的权限串变了，本类的前提需要重新审：" + connectionAuthority);

            String resourceAuthority = preAuthorizeOf(
                    InfrastructureResourceLocatorController.class.getMethod(
                            "searchByPost", InfrastructureResourceQuery.class));
            assertTrue(resourceAuthority.contains("infra:resource-locator:view"),
                    "资源搜索端点的权限串变了，本类的前提需要重新审：" + resourceAuthority);

            assertEquals(connectionAuthority, preAuthorizeOf(handlerNamed("save")),
                    "save（连接域）的权限串与连接列表端点不再一致 —— "
                            + "两处漂移就会出现一类用户能枚举另一类东西");
            assertEquals(resourceAuthority, preAuthorizeOf(handlerNamed("saveResourceLocator")),
                    "saveResourceLocator（资源域）的权限串与资源搜索端点不再一致 —— "
                            + "两处漂移就会出现一类用户能枚举另一类东西");
        }

        /**
         * 🔴 <b>list / delete 是两权之一的粗门禁</b>：视图行是当前用户自己的私有
         * UI 状态（读写按 user_id 等值下推），列/删自己的视图不披露未授权数据；
         * 真正的数据门禁在视图被套用时由各列表端点执行。粗门禁必须<b>恰好包含两个
         * 域的数据权限</b>——少一个是把某个域的用户挡在门外（他连自己的视图都看不到），
         * 多一个别的权限是无据放宽。
         */
        @Test
        void listAndDeleteAreCoarseGatedOnEitherDomainViewAuthority() throws Exception {
            String connectionAuthority = preAuthorizeOf(
                    InfrastructureConnectionController.class.getMethod(
                            "list", InfrastructureConnectionQuery.class));
            String resourceAuthority = preAuthorizeOf(
                    InfrastructureResourceLocatorController.class.getMethod(
                            "searchByPost", InfrastructureResourceQuery.class));
            for (String handler : new String[] {"list", "delete"}) {
                String actual = preAuthorizeOf(handlerNamed(handler));
                assertTrue(actual.contains(connectionAuthority)
                                && actual.contains(resourceAuthority),
                        handler + " 的粗门禁缺了某个域的数据权限：" + actual);
            }
        }

        /** 每个 handler 都必须有 {@code @PreAuthorize}；漏一个就是一个裸端点。 */
        @Test
        void noHandlerIsLeftUnguarded() {
            for (Method method : InfrastructureSavedViewController.class.getDeclaredMethods()) {
                if (!isHandler(method)) {
                    continue;
                }
                assertNotNull(method.getAnnotation(PreAuthorize.class),
                        "handler " + method.getName() + " 没有 @PreAuthorize —— 裸端点");
            }
        }

        /**
         * 🔴 <b>没有任何端点参数能携带身份</b>。
         *
         * <p>「身份从请求参数取」是本任务被反复强调的禁忌，而它在代码里的形态就是
         * 一个叫 {@code userId} 的 {@code @RequestParam} / {@code @PathVariable}。
         * 这条断言让它<b>在结构上可被检测</b>，而不是靠后人记得。</p>
         */
        @Test
        void noEndpointAcceptsAnIdentityCarryingParameter() {
            for (Method method : InfrastructureSavedViewController.class.getDeclaredMethods()) {
                if (!isHandler(method)) {
                    continue;
                }
                for (Annotation[] perParam : method.getParameterAnnotations()) {
                    for (Annotation annotation : perParam) {
                        String bound = boundName(annotation);
                        if (bound == null) {
                            continue;
                        }
                        String lower = bound.toLowerCase(Locale.ROOT);
                        assertFalse(lower.contains("user") || lower.contains("owner"),
                                method.getName() + " 有一个可携带身份的入参 " + bound
                                        + " —— 身份只能来自 InfrastructureSecurityContext，"
                                        + "从请求参数取等于让调用者自称是谁");
                    }
                }
            }
        }

        /**
         * 🔴 <b>每个页面域都必须有分权的保存端点</b>（单域时代那条「一刀切单权限串
         * 在第二个域出现时必须演进」的预言守卫，演进后的形态）。
         *
         * <p>遍历 {@link InfrastructureSavedViewCodec#supportedScopes()}：每多一个域，
         * 就必须存在一个用「该域数据端点权限串」把门的保存 handler——否则那个域的
         * 视图要么被无权者写入（数据端点权限串没对上），要么该域的合法用户存不了
         * 自己的视图。当前两域的落位：connections→save、resource-locator→
         * saveResourceLocator；第三个域出现时本条会红，提醒补端点。</p>
         */
        @Test
        void everyPageDomainHasASaveEndpointGuardedByItsOwnDataAuthority() throws Exception {
            String connectionAuthority = preAuthorizeOf(
                    InfrastructureConnectionController.class.getMethod(
                            "list", InfrastructureConnectionQuery.class));
            String resourceAuthority = preAuthorizeOf(
                    InfrastructureResourceLocatorController.class.getMethod(
                            "searchByPost", InfrastructureResourceQuery.class));

            Set<String> guardedScopes = new HashSet<String>();
            for (String handler : HANDLERS) {
                String authority = preAuthorizeOf(handlerNamed(handler));
                if (authority.equals(connectionAuthority)) {
                    guardedScopes.add(CONNECTIONS);
                } else if (authority.equals(resourceAuthority)) {
                    guardedScopes.add(RESOURCE_LOCATOR);
                }
            }
            assertEquals(new TreeSet<String>(InfrastructureSavedViewCodec.supportedScopes()),
                    new TreeSet<String>(guardedScopes),
                    "存在没有分权保存端点的页面域——该域的视图写路径没有被"
                            + "「视图所收窄的那份数据」的权限串把门");
        }

        // ------------------------------------------------------------ 端点坐标

        /** 基址必须是 {@code /api/infrastructure/}——{@code /api/infra/} 在全模块不存在。 */
        @Test
        void theBasePathIsTheOneThisModuleActuallyUses() {
            RequestMapping mapping =
                    InfrastructureSavedViewController.class.getAnnotation(RequestMapping.class);
            assertNotNull(mapping);
            assertEquals("/api/infrastructure/saved-views", mapping.value()[0]);
        }

        /** HTTP 动词各就各位：列表 GET、两个保存 POST（按 consumes 分域）、删除 DELETE /{id}。 */
        @Test
        void theHttpVerbsMatchWhatEachOperationActuallyDoes() throws Exception {
            assertNotNull(handlerNamed("list").getAnnotation(GetMapping.class));
            assertNotNull(handlerNamed("save").getAnnotation(PostMapping.class));
            assertNotNull(handlerNamed("saveResourceLocator").getAnnotation(PostMapping.class));
            DeleteMapping delete = handlerNamed("delete").getAnnotation(DeleteMapping.class);
            assertNotNull(delete);
            assertEquals("/{id}", delete.value()[0]);
        }

        /**
         * JSON 请求体必须被挡成 415，不能静默存下一个空视图。
         *
         * <p>连接域保存端点没有 {@code @RequestBody}，条件按请求参数绑定。若放任
         * {@code application/json} 进来，Spring MVC 不报错、整个忽略请求体——存下的是
         * 条件为空的视图，而那恰好是合法的「全部连接」视图，事后无从发现。
         * 这是最难排查的一类失效：调用成功、数据合法、内容是错的。</p>
         *
         * <p>断言否定式 {@code consumes}：而不是正向限定 form-urlencoded——无请求体的
         * POST 通常不带 {@code Content-Type}，正向限定会把「条件全走 query string」
         * 这种完全正确的调用也挡掉。</p>
         */
        @Test
        void aJsonBodyIsRejectedRatherThanSilentlySavingAnEmptyView() throws Exception {
            PostMapping save = handlerNamed("save").getAnnotation(PostMapping.class);
            assertNotNull(save);
            assertEquals(1, save.consumes().length,
                    "保存端点必须声明 consumes，否则 JSON 请求体会被静默忽略并存下空视图");
            assertEquals("!" + MediaType.APPLICATION_JSON_VALUE, save.consumes()[0],
                    "必须是否定式排除 JSON；正向限定会把无 Content-Type 的 query-string 调用也挡掉");
        }

        /**
         * 资源域保存端点必须<b>正向</b>只认 JSON，且真的有 {@code @RequestBody}：
         * 它与连接域端点同路径、仅凭 consumes 互补区分——正向限定一旦漂移成否定式，
         * 两个同路径 POST 的路由会重叠（Spring 启动即 Ambiguous mapping）或 JSON 调用
         * 撞进连接域分支被 415。
         */
        @Test
        void theResourceSaveEndpointIsTheJsonShapedTwinOfTheConnectionsOne() throws Exception {
            PostMapping resourceSave =
                    handlerNamed("saveResourceLocator").getAnnotation(PostMapping.class);
            assertNotNull(resourceSave);
            assertEquals(1, resourceSave.consumes().length,
                    "资源域保存端点必须正向声明 consumes，与连接域的 !json 分支互补");
            assertEquals(MediaType.APPLICATION_JSON_VALUE, resourceSave.consumes()[0]);
            boolean hasRequestBody = false;
            for (Annotation annotation
                    : handlerNamed("saveResourceLocator").getParameterAnnotations()[2]) {
                if (annotation instanceof org.springframework.web.bind.annotation.RequestBody) {
                    hasRequestBody = true;
                }
            }
            assertTrue(hasRequestBody,
                    "资源域保存端点的查询参数必须有 @RequestBody——缺了它 JSON 体被静默忽略，"
                            + "存下空视图且事后无从发现（连接域 415 守卫的同款理由）");
        }

        /** 视图里装的是环境、实例名这些坐标值本身，不进任何缓存。 */
        @Test
        void everyResponseIsMarkedNoStore() {
            login(7L);
            controller.save("生产异常", CONNECTIONS, queryOf("prod"));
            for (ResponseEntity<?> response : Arrays.<ResponseEntity<?>>asList(
                    controller.list(CONNECTIONS),
                    controller.save("生产异常", CONNECTIONS, queryOf("prod")),
                    controller.saveResourceLocator("漂移排障", RESOURCE_LOCATOR,
                            resourceQueryOf("prod")),
                    controller.delete(1L))) {
                assertEquals("no-store", response.getHeaders().getCacheControl(),
                        "响应没标 no-store —— 视图里装的是环境、实例名这些坐标值本身");
                assertEquals("no-cache", response.getHeaders().getFirst("Pragma"));
            }
        }

        // ------------------------------------------------------------ 行为

        /** 端点把活转给服务层，出参形状是 {@code Result.ok(...)}。 */
        @Test
        void theEndpointsDelegateAndWrapInResultOk() {
            login(7L);

            Result<InfrastructureSavedViewVO> saved =
                    controller.save("生产异常", CONNECTIONS, queryOf("prod")).getBody();
            assertNotNull(saved);
            assertEquals(200, saved.getCode());
            assertEquals("生产异常", saved.getData().getName());
            assertEquals(InfrastructureSavedViewCodec.encode(queryOf("prod")),
                    saved.getData().getFilterJson());

            Result<InfrastructureSavedViewVO> resourceSaved = controller
                    .saveResourceLocator("漂移排障", RESOURCE_LOCATOR, resourceQueryOf("prod"))
                    .getBody();
            assertNotNull(resourceSaved);
            assertEquals(RESOURCE_LOCATOR, resourceSaved.getData().getScope());
            assertEquals(InfrastructureSavedViewCodec.encodeResource(resourceQueryOf("prod")),
                    resourceSaved.getData().getFilterJson(),
                    "资源域端点把资源查询交给了错误的编解码器");

            Result<List<InfrastructureSavedViewVO>> listed =
                    controller.list(RESOURCE_LOCATOR).getBody();
            assertNotNull(listed);
            assertEquals(1, listed.getData().size());

            Result<Boolean> deleted = controller.delete(resourceSaved.getData().getId()).getBody();
            assertNotNull(deleted);
            assertTrue(deleted.getData());
            assertTrue(controller.list(RESOURCE_LOCATOR).getBody().getData().isEmpty());
        }

        /**
         * 🔴 端到端的隔离：A 存的视图，B 从<b>同一个端点</b>读不到、也删不掉。
         * 服务层已有同款断言，这一条证明端点没有在中间把身份换掉。
         */
        @Test
        void theEndpointItselfNeverLeaksOneUsersViewsToAnother() {
            login(7L);
            Long aliceViewId =
                    controller.save("A 的视图", CONNECTIONS, queryOf("prod")).getBody().getData().getId();

            login(8L);
            assertTrue(controller.list(CONNECTIONS).getBody().getData().isEmpty(),
                    "B 从端点读到了 A 的视图");
            assertFalse(controller.delete(aliceViewId).getBody().getData(),
                    "B 从端点删掉了 A 的视图");

            login(7L);
            assertEquals(1, controller.list(CONNECTIONS).getBody().getData().size(),
                    "A 的视图被 B 删掉了");
        }

        /** 分页不会被存进视图——存视图的人不该分享出一个停在第 7 页的链接。 */
        @Test
        void pagingFromTheRequestNeverEndsUpInTheSavedView() {
            login(7L);
            InfrastructureConnectionQuery query = queryOf("prod");
            query.setPageNum(7);
            query.setPageSize(50);

            String stored = controller.save("生产异常", CONNECTIONS, query)
                    .getBody().getData().getFilterJson();
            assertFalse(stored.contains("page"), "分页被存进了视图：" + stored);
        }

        // ------------------------------------------------------------ 脚手架

        private static String preAuthorizeOf(Method method) {
            PreAuthorize annotation = method.getAnnotation(PreAuthorize.class);
            assertNotNull(annotation, method.getName() + " 没有 @PreAuthorize");
            // 折叠空白：注解值可能为了排版被拆成多行字符串拼接
            return annotation.value().replaceAll("\\s+", " ").trim();
        }

        private static Method handlerNamed(String name) {
            for (Method method : InfrastructureSavedViewController.class.getDeclaredMethods()) {
                if (method.getName().equals(name)) {
                    return method;
                }
            }
            throw new AssertionError("控制器上找不到 handler " + name);
        }

        /** 公开的实例方法即 handler（私有 noStore 之类不算）。 */
        private static boolean isHandler(Method method) {
            return java.lang.reflect.Modifier.isPublic(method.getModifiers())
                    && !method.isSynthetic();
        }

        private static String boundName(Annotation annotation) {
            if (annotation instanceof RequestParam) {
                return ((RequestParam) annotation).value();
            }
            if (annotation instanceof PathVariable) {
                return ((PathVariable) annotation).value();
            }
            return null;
        }

        private void login(long id) {
            Set<String> perms = new HashSet<String>();
            perms.add("infra:connection:view");
            security.user = new InfraUser(id, "user-" + id, perms);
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

        /** 按 user_id 真隔离的内存表，语义与 XML 的 WHERE 子句一致（同 ServiceTest）。 */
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
        }
    }


    // ──── InfrastructureExceptionHandlerTest ────

    /**
     * F3 enrichment errorCode 通道：starter 自带 Advice 接管 infra 异常后，宿主
     * GlobalExceptionHandler 的 AuditContext.setErrorCode 喂码点经
     * InfrastructureAuditEnrichment.setErrorCode 续接（CatalogException →
     * errorCode.name()；AccessDeniedException → SCOPE_FORBIDDEN；BizException
     * 按其错误码形态即 message；Spring MVC 绑定异常（含 @Valid 校验失败）
     * → INVALID_REQUEST），且响应契约不变。注意与
     * InfrastructureErrorCodeExtractorImpl 分工不同而非映射一致：extractor 供宿主
     * 审计切面兜底提取、对 BizException 返回 null；本 Advice 在异常处理点直写
     * 审计上下文。
     */
    static class InfrastructureExceptionHandlerTest {

        private final InfrastructureAuditEnrichment enrichment =
                mock(InfrastructureAuditEnrichment.class);
        private final InfrastructureExceptionHandler handler =
                new InfrastructureExceptionHandler(enrichment);

        @Test
        void catalogExceptionFeedsCatalogErrorCodeName() {
            ResponseEntity<Result<InfrastructureErrorVO>> response =
                    handler.handleInfrastructureCatalogException(
                            new InfrastructureCatalogException(
                                    InfrastructureCatalogErrorCode.RESOURCE_NOT_FOUND));

            verify(enrichment).setErrorCode("RESOURCE_NOT_FOUND");
            assertEquals(HttpStatus.NOT_FOUND, response.getStatusCode());
            assertEquals("RESOURCE_NOT_FOUND", response.getBody().getData().getErrorCode());
        }

        @Test
        void bizExceptionFeedsItsMessageAsErrorCode() {
            // 2026-11-23 P0：业务错必须回真实 HTTP 400，而不是 200 + 信封 400。
            // 响应体形状不变；这里同时钉状态码与信封，防只改一半。
            ResponseEntity<Result<Void>> response =
                    handler.handleBizException(new BizException("PERMISSION_DENIED"));
            Result<Void> result = response.getBody();

            verify(enrichment).setErrorCode("PERMISSION_DENIED");
            assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
            assertEquals(400, result.getCode());
            assertEquals("PERMISSION_DENIED", result.getMessage());
        }

        @Test
        void accessDeniedFeedsScopeForbidden() {
            ResponseEntity<Result<InfrastructureErrorVO>> response =
                    handler.handleAccessDenied(new AccessDeniedException("denied"));

            verify(enrichment).setErrorCode("SCOPE_FORBIDDEN");
            assertEquals(HttpStatus.FORBIDDEN, response.getStatusCode());
            assertEquals("SCOPE_FORBIDDEN", response.getBody().getData().getErrorCode());
        }

        @Test
        void missingParameterFeedsInvalidRequest() {
            ResponseEntity<Result<InfrastructureErrorVO>> response =
                    handler.handleInvalidRequestBinding(
                            new MissingServletRequestParameterException(
                                    "structureStatuses", "java.util.List"));

            verify(enrichment).setErrorCode("INVALID_REQUEST");
            assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
            assertEquals("INVALID_REQUEST", response.getBody().getData().getErrorCode());
        }

        @Test
        void typeMismatchFeedsInvalidRequestWithoutEchoingRawValue() {
            ResponseEntity<Result<InfrastructureErrorVO>> response =
                    handler.handleInvalidRequestBinding(
                            new MethodArgumentTypeMismatchException(
                                    "STRUCTURE_CONSISTENT", String.class, "structureStatuses",
                                    null, new IllegalArgumentException("mismatch")));

            verify(enrichment).setErrorCode("INVALID_REQUEST");
            assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
            assertEquals("INVALID_REQUEST", response.getBody().getData().getErrorCode());
            // 安全文案不回显非法值原文（Lombok @Value 访问器为 getMessage()）
            assertFalse(response.getBody().getData().getMessage()
                    .contains("STRUCTURE_CONSISTENT"));
        }

        @Test
        void beanValidationFailureFeedsInvalidRequest() {
            ResponseEntity<Result<InfrastructureErrorVO>> response =
                    handler.handleInvalidRequestBinding(
                            new MethodArgumentNotValidException(
                                    null, new BeanPropertyBindingResult(new Object(), "request")));

            verify(enrichment).setErrorCode("INVALID_REQUEST");
            assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
            assertEquals("INVALID_REQUEST", response.getBody().getData().getErrorCode());
        }

        @Test
        void adviceOrderBeatsHostCatchAll() {
            // 1.0.6：宿主裸 catch-all @ExceptionHandler(Exception.class) 注册序先于本 advice 时，
            // 域码分层整体失效（响应体无 data.errorCode，前端无码可归因——quotehub 本地实测：
            // ROCKETMQ topic-config 的 UNSUPPORTED_RESOURCE_TYPE 被包成 HTTP 200 + code=500）。
            // 钉死：本 advice 必须显式 @Order 且优先级高于 Spring 默认（LOWEST_PRECEDENCE）。
            org.springframework.core.annotation.Order order =
                    InfrastructureExceptionHandler.class.getAnnotation(
                            org.springframework.core.annotation.Order.class);
            assertNotNull(order, "advice must declare @Order to beat host catch-all");
            assertTrue(order.value() < org.springframework.core.Ordered.LOWEST_PRECEDENCE,
                    "advice order must precede host default");
        }

        @Test
        void historyNotAvailableMapsTo409WithStableCode() {
            // 2026-11-20：HISTORY_NOT_AVAILABLE 是「当前数据面不具备历史查询能力」——
            // 与 404（没有历史）/ 504（数据面超时）都必须可区分，409 语义最贴切
            // （请求与资源都在，冲突在能力面）。
            ResponseEntity<Result<InfrastructureErrorVO>> response =
                    handler.handleConfigCenterException(new io.github.dengmeiluan.infra.catalog
                            .InfrastructureConfigCenterException(
                            io.github.dengmeiluan.infra.catalog.InfrastructureConfigCenterErrorCode
                                    .HISTORY_NOT_AVAILABLE));

            verify(enrichment).setErrorCode("HISTORY_NOT_AVAILABLE");
            assertEquals(HttpStatus.CONFLICT, response.getStatusCode());
            assertEquals("HISTORY_NOT_AVAILABLE",
                    response.getBody().getData().getErrorCode());
        }
    }


    // ──── InfrastructureConfigCenterControllerTest ────

    static class InfrastructureConfigCenterControllerTest {

        private final InfrastructureConfigCenterService service =
                mock(InfrastructureConfigCenterService.class);
        private final InfrastructureAuditEnrichment enrichment =
                mock(InfrastructureAuditEnrichment.class);
        private final InfrastructureAuditDigestService digestService =
                mock(InfrastructureAuditDigestService.class);
        // 2026-11-21 写侧闭环：controller 增发布记录查询（GET /publish-audit）→ 审计服务入构造
        private final InfrastructureConfigPublishAuditService publishAuditService =
                mock(InfrastructureConfigPublishAuditService.class);
        private final InfrastructureConfigCenterController controller =
                new InfrastructureConfigCenterController(service, enrichment, digestService, publishAuditService);

        @Test
        void diffEndpointRequiresConfigViewAndNeverLeaksContentIntoAudit() {
            when(digestService.digestKeyword(anyString())).thenReturn("c-q=abc");
            when(service.diffConfig("qa", "DEFAULT_GROUP", "a.properties",
                    "uat", "DEFAULT_GROUP", null, false, false))
                    .thenReturn(InfrastructureConfigDiffVO.builder()
                            .paired(true).pairingRule("EXACT")
                            .leftNamespaceId("qa").leftGroup("DEFAULT_GROUP").leftDataId("a.properties")
                            .rightNamespaceId("uat").rightGroup("DEFAULT_GROUP").rightDataId("a.properties")
                            .changedLines(1).identical(false).lines(Collections.emptyList())
                            .build());

            controller.diff("qa", "DEFAULT_GROUP", "a.properties",
                    "uat", "DEFAULT_GROUP", null, false, false, request());

            // 2026-11-21 R149：两开关缺省 false——不传参数的既有调用方默认行为零变化
            verify(service).diffConfig("qa", "DEFAULT_GROUP", "a.properties",
                    "uat", "DEFAULT_GROUP", null, false, false);

            ArgumentCaptor<String> captor = ArgumentCaptor.forClass(String.class);
            verify(enrichment, org.mockito.Mockito.atLeastOnce()).setResource(captor.capture());
            boolean anyPairsFlag = false;
            for (String resource : captor.getAllValues()) {
                assertTrue(resource.contains("CONFIG_DIFF"), "审计串应标记动作类型");
                if (resource.contains("paired=")) {
                    anyPairsFlag = true;
                }
            }
            assertTrue(anyPairsFlag, "至少一条审计串要记录是否配上对（STARTED 那条不含）");
        }

        /**
         * 2026-11-21 R149：/diff 的 ignoreWhitespace / ignoreComments 两个可选查询参数
         * 必须同时满足三件事才算接通：①参数名逐字（前端按此契约接线）；②进
         * requireOnly 白名单（漏登记会 400 INVALID_REQUEST，功能直接不可用）；
         * ③原样透传到服务层。本仓库无 MockMvc 设施（全模块零引用），沿用本类惯例：
         * mock 带 parameterMap 的 request 直接调方法。
         */
        @Test
        void diffPassesIgnoreSwitchesToService() {
            when(digestService.digestKeyword(anyString())).thenReturn("c-q=abc");
            when(service.diffConfig("qa", "DEFAULT_GROUP", "a.properties",
                    "uat", "DEFAULT_GROUP", null, true, true))
                    .thenReturn(InfrastructureConfigDiffVO.builder()
                            .paired(true).pairingRule("EXACT")
                            .leftNamespaceId("qa").leftGroup("DEFAULT_GROUP").leftDataId("a.properties")
                            .rightNamespaceId("uat").rightGroup("DEFAULT_GROUP").rightDataId("a.properties")
                            .identical(true).lines(Collections.emptyList())
                            .build());
            Map<String, String[]> params = new LinkedHashMap<String, String[]>();
            params.put("leftNamespaceId", new String[] {"qa"});
            params.put("leftGroup", new String[] {"DEFAULT_GROUP"});
            params.put("leftDataId", new String[] {"a.properties"});
            params.put("rightNamespaceId", new String[] {"uat"});
            params.put("rightGroup", new String[] {"DEFAULT_GROUP"});
            params.put("ignoreWhitespace", new String[] {"true"});
            params.put("ignoreComments", new String[] {"true"});
            HttpServletRequest request = mock(HttpServletRequest.class);
            when(request.getParameterMap()).thenReturn(params);

            controller.diff("qa", "DEFAULT_GROUP", "a.properties",
                    "uat", "DEFAULT_GROUP", null, true, true, request);

            verify(service).diffConfig("qa", "DEFAULT_GROUP", "a.properties",
                    "uat", "DEFAULT_GROUP", null, true, true);
        }

        @Test
        void everyEndpointIsGetAndRequiresConfigViewAuthority() {
            RequestMapping classMapping =
                    InfrastructureConfigCenterController.class.getAnnotation(RequestMapping.class);
            assertNotNull(classMapping);
            assertTrue(classMapping.value()[0].startsWith("/api/infrastructure/config-center"));

            List<String> checked = new ArrayList<>();
            for (Method method : InfrastructureConfigCenterController.class.getDeclaredMethods()) {
                GetMapping get = method.getAnnotation(GetMapping.class);
                if (get == null) {
                    continue;
                }
                PreAuthorize guard = method.getAnnotation(PreAuthorize.class);
                assertNotNull(guard, method.getName() + " 缺少权限注解");
                assertTrue(guard.value().contains("infra:config:view"),
                        method.getName() + " 权限点必须是 infra:config:view");
                checked.add(method.getName());
            }
            assertTrue(checked.contains("namespaces"));
            assertTrue(checked.contains("configs"));
            assertTrue(checked.contains("config"));
        }

        @Test
        void auditResourceNeverCarriesConfigContent() {
            when(digestService.digestKeyword(anyString())).thenReturn("c-q=abc");
            when(service.getConfig("n-qa", "DEFAULT_GROUP", "a.properties"))
                    .thenReturn(InfrastructureConfigContentVO.builder()
                            .namespaceId("n-qa").group("DEFAULT_GROUP").dataId("a.properties")
                            .format("PROPERTIES").content("password=super-secret")
                            .sizeBytes(20L).truncated(false).publicGroup(true).build());

            controller.config("n-qa", "DEFAULT_GROUP", "a.properties", request());

            ArgumentCaptor<String> captor = ArgumentCaptor.forClass(String.class);
            verify(enrichment, org.mockito.Mockito.atLeastOnce()).setResource(captor.capture());
            for (String resource : captor.getAllValues()) {
                assertFalse(resource.contains("super-secret"), "审计串泄露了配置原文");
            }
        }

        @Test
        void namespacesReportsCountsToTheAuditTrail() {
            when(service.listNamespaces()).thenReturn(Collections.emptyList());
            controller.namespaces(request());
            verify(enrichment).setOutcomeCounts(0, 0, 0, 0);
        }

        @Test
        void historyEndpointsNeverLeakContentIntoAudit() {
            when(digestService.digestKeyword(anyString())).thenReturn("c-q=abc");
            when(service.listHistory("n-qa", "DEFAULT_GROUP", "a.properties", 1, 10))
                    .thenReturn(InfrastructureConfigHistoryVO.builder()
                            .namespaceId("n-qa").group("DEFAULT_GROUP").dataId("a.properties")
                            .available(true).pageNum(1).pageSize(10).totalCount(1L)
                            .totalPages(1).records(Collections.singletonList(
                                    new InfrastructureConfigHistoryVO.HistoryItemVO(
                                            4021L, "2026-11-19 10:15:30", "a1b2c3")))
                            .build());
            when(service.getHistoryContent("n-qa", "DEFAULT_GROUP", "a.properties", 4021L))
                    .thenReturn(InfrastructureConfigHistoryContentVO.builder()
                            .namespaceId("n-qa").group("DEFAULT_GROUP").dataId("a.properties")
                            .nid(4021L).content("password=historical-secret")
                            .masked(true).truncated(false).build());

            controller.history("n-qa", "DEFAULT_GROUP", "a.properties", 1, 10, request());
            controller.historyContent("n-qa", "DEFAULT_GROUP", "a.properties", 4021L, request());

            ArgumentCaptor<String> captor = ArgumentCaptor.forClass(String.class);
            verify(enrichment, org.mockito.Mockito.atLeastOnce()).setResource(captor.capture());
            for (String resource : captor.getAllValues()) {
                assertTrue(resource.contains("CONFIG_HISTORY"), "审计串应标记动作类型");
                assertFalse(resource.contains("historical-secret"),
                        "历史原文（含旧口令）不得进审计串");
            }
        }

        // ── 2026-11-20：search-content（REST 化，契约字段名前端已按此实现，不可变）──

        @Test
        @SuppressWarnings("unchecked")
        void searchContentReturnsContractFieldsExactlyAndDigestsKeyword() {
            when(digestService.digestKeyword(anyString())).thenReturn("c-q=abc");
            // keyword 原样下服务（trim 在服务编排内做）、回显 trim 后的形态
            when(service.searchContent(" jdbc-old-host ", "n-qa", null))
                    .thenReturn(searchResult());

            ResponseEntity<Result<Map<String, Object>>> response = controller.searchContent(
                    " jdbc-old-host ", "n-qa", null, 20, request());

            Map<String, Object> body = response.getBody().getData();
            assertEquals(new java.util.LinkedHashSet<String>(Arrays.asList(
                    "keyword", "scannedConfigs", "matches", "truncated", "errors", "durationMs", "source")),
                    body.keySet(), "顶层字段与前端契约逐字段一致（字段名不可变），实际=" + body.keySet());
            assertEquals("nacos-live", body.get("source"));
            assertEquals("jdbc-old-host", body.get("keyword"), "回显去掉首尾空白");
            assertEquals(Integer.valueOf(2), body.get("scannedConfigs"));
            List<Map<String, Object>> matches = (List<Map<String, Object>>) body.get("matches");
            assertEquals(2, matches.size());
            assertEquals(new java.util.LinkedHashSet<String>(Arrays.asList(
                    "namespaceId", "group", "dataId", "lineNumber", "preview", "secretLine")),
                    matches.get(0).keySet(), "命中行字段与契约一致");
            assertEquals(Integer.valueOf(2), matches.get(0).get("lineNumber"));
            assertEquals(Boolean.FALSE, matches.get(0).get("secretLine"));
            assertTrue(String.valueOf(matches.get(0).get("preview")).contains("old-host"));
            // 密钥行：字段仍在、preview 为 null（坐标-only，字段缺席会让前端判空逻辑分叉）
            assertEquals(Boolean.TRUE, matches.get(1).get("secretLine"));
            assertNull(matches.get(1).get("preview"));
            assertEquals(Boolean.FALSE, body.get("truncated"));
            List<Map<String, Object>> errors = (List<Map<String, Object>>) body.get("errors");
            assertEquals(1, errors.size());
            assertEquals("broken.yaml", errors.get(0).get("dataId"));
            assertEquals("CONFIG_NOT_FOUND", errors.get(0).get("error"));
            assertEquals(Long.valueOf(5L), body.get("durationMs"));

            // 审计纪律：keyword 很可能就是被搜的那个密码——只进摘要，绝不原文入审计串
            verify(digestService).digestKeyword(" jdbc-old-host ");
            ArgumentCaptor<String> auditCaptor = ArgumentCaptor.forClass(String.class);
            verify(enrichment, org.mockito.Mockito.atLeastOnce()).setResource(auditCaptor.capture());
            for (String resource : auditCaptor.getAllValues()) {
                assertTrue(resource.contains("CONFIG_SEARCH_CONTENT"), "审计串应标记动作类型");
                assertFalse(resource.contains("jdbc-old-host"),
                        "关键词原文（可能就是口令本身）不得进审计串");
            }
        }

        @Test
        @SuppressWarnings("unchecked")
        void searchContentTruncatesMatchesToPageSizeAndFlagsIt() {
            when(digestService.digestKeyword(anyString())).thenReturn("c-q=abc");
            when(service.searchContent("kw", "n-qa", null)).thenReturn(searchResult());

            ResponseEntity<Result<Map<String, Object>>> response = controller.searchContent(
                    "kw", "n-qa", null, 1, request());

            Map<String, Object> body = response.getBody().getData();
            List<Map<String, Object>> matches = (List<Map<String, Object>>) body.get("matches");
            assertEquals(1, matches.size(), "命中超 pageSize 只保留前 pageSize 条");
            assertEquals(Boolean.TRUE, body.get("truncated"), "截断必须如实标注");
        }

        @Test
        void searchContentRejectsBlankKeywordAsBadRequest() {
            assertThrows(BizException.class,
                    () -> controller.searchContent("   ", "n-qa", null, 20, request()));
        }

        // ── 2026-11-20：listeners（不可用 → 409，判例同 history）──

        @Test
        @SuppressWarnings("unchecked")
        void listenersMapsNotAvailableTo409WithSameShapeAsAdvice() {
            when(digestService.digestKeyword(anyString())).thenReturn("c-q=abc");
            when(service.listConfigListeners("n-qa", "DEFAULT_GROUP", "app.properties"))
                    .thenThrow(new io.github.dengmeiluan.infra.catalog
                            .InfrastructureConfigCenterException(
                            io.github.dengmeiluan.infra.catalog.InfrastructureConfigCenterErrorCode
                                    .LISTENER_NOT_AVAILABLE));

            ResponseEntity<?> response = controller.listeners(
                    "n-qa", "DEFAULT_GROUP", "app.properties", request());

            assertEquals(HttpStatus.CONFLICT, response.getStatusCode(),
                    "409：请求没错、资源也在——是当前数据面不具备该能力（history 判例）");
            Result<InfrastructureErrorVO> body = (Result<InfrastructureErrorVO>) response.getBody();
            assertEquals("LISTENER_NOT_AVAILABLE", body.getData().getErrorCode());
            assertNotNull(body.getMessage());
            verify(enrichment).setErrorCode("LISTENER_NOT_AVAILABLE");
        }

        @Test
        @SuppressWarnings("unchecked")
        void listenersHappyPathReturnsVoAndAuditsCoordinatesOnly() {
            when(digestService.digestKeyword(anyString())).thenReturn("c-q=abc");
            InfrastructureConfigListenersVO vo = new InfrastructureConfigListenersVO(
                    "n-qa", "DEFAULT_GROUP", "app.properties", true,
                    Collections.singletonList(new NacosConfigListenerItem(
                            "10.0.0.1", "orders", "Nacos-Java-Client:v2.1.0", "a1b2c3", null)));
            when(service.listConfigListeners("n-qa", null, "app.properties")).thenReturn(vo);

            ResponseEntity<?> response =
                    controller.listeners("n-qa", null, "app.properties", request());

            Result<InfrastructureConfigListenersVO> body =
                    (Result<InfrastructureConfigListenersVO>) response.getBody();
            assertSame(vo, body.getData());
            ArgumentCaptor<String> captor = ArgumentCaptor.forClass(String.class);
            verify(enrichment, org.mockito.Mockito.atLeastOnce()).setResource(captor.capture());
            for (String resource : captor.getAllValues()) {
                assertTrue(resource.contains("CONFIG_LISTENERS"), "审计串应标记动作类型");
                assertFalse(resource.contains("app.properties"),
                        "Data ID 走摘要，不进审计串原文");
            }
        }

        private static ConfigContentSearchResult searchResult() {
            return new ConfigContentSearchResult(2, Arrays.asList(
                    new ConfigContentSearchResult.Match("n-qa", "DEFAULT_GROUP", "app.yaml", 2,
                            "url=jdbc:mysql://old-host:3306/db", false, false),
                    new ConfigContentSearchResult.Match("n-qa", "DEFAULT_GROUP", "secret.yaml", 1,
                            null, true, false)),
                    false,
                    Collections.singletonList(new ConfigContentSearchResult.SearchError(
                            "broken.yaml", "CONFIG_NOT_FOUND")),
                    5L);
        }

        // ── 2026-11-21：配置写路径（GET /config ETag 取码 + POST /publish）──

        @Test
        void configEndpointCarriesETagEqualToContentMd5() {
            when(digestService.digestKeyword(anyString())).thenReturn("c-q=abc");
            when(service.getConfig("n-qa", "DEFAULT_GROUP", "a.properties"))
                    .thenReturn(InfrastructureConfigContentVO.builder()
                            .namespaceId("n-qa").group("DEFAULT_GROUP").dataId("a.properties")
                            .format("PROPERTIES").content("password=super-secret")
                            .sizeBytes(20L).truncated(false).publicGroup(true).build());

            ResponseEntity<Result<InfrastructureConfigContentVO>> response =
                    controller.config("n-qa", "DEFAULT_GROUP", "a.properties", request());

            // ETag = 响应体内容的 MD5（hex 小写，RFC 7232 实体标签带引号）——
            // 编辑器乐观锁的取码通道，保存时原样回传为 POST /publish 的 baseMd5
            assertEquals("\"" + md5Hex("password=super-secret") + "\"",
                    response.getHeaders().getFirst(HttpHeaders.ETAG),
                    "ETag 必须等于内容 MD5（hex 小写加引号）");
            assertEquals("password=super-secret", response.getBody().getData().getContent(),
                    "响应体不得因加头而变化");
            assertEquals("no-store", response.getHeaders().getCacheControl(),
                    "加 ETag 不改变 no-store 语义（配置原文不可被中间缓存留存）");
        }

        @Test
        void publishEndpointRequiresBothViewAndWriteAuthorities() throws Exception {
            Method publish = InfrastructureConfigCenterController.class
                    .getDeclaredMethod("publish",
                            InfrastructureConfigPublishRequest.class, HttpServletRequest.class);
            PostMapping post = publish.getAnnotation(PostMapping.class);
            assertNotNull(post, "publish 必须是 POST（写动作不得挂在 GET 上）");
            assertEquals("/publish", post.value()[0]);
            PreAuthorize guard = publish.getAnnotation(PreAuthorize.class);
            assertNotNull(guard, "publish 缺少权限注解");
            assertTrue(guard.value().contains("infra:config:view"),
                    "写的人必须先能看（取不到原文与 ETag 构造不出 baseMd5）");
            assertTrue(guard.value().contains("infra:config:write"),
                    "写权限点必须是独立的 infra:config:write");
        }

        @Test
        void publishDelegatesToServiceAndNeverLeaksContentIntoAudit() {
            when(digestService.digestKeyword(anyString())).thenReturn("c-q=abc");
            InfrastructureConfigPublishResult outcome = new InfrastructureConfigPublishResult(
                    "n-qa", "DEFAULT_GROUP", "a.properties", "0a1b2c3d4e5f60718293a4b5c6d7e8f9", 123L);
            when(service.publish(any(InfrastructureConfigPublishRequest.class))).thenReturn(outcome);
            InfrastructureConfigPublishRequest body = new InfrastructureConfigPublishRequest();
            body.setNamespaceId("n-qa");
            body.setGroup("DEFAULT_GROUP");
            body.setDataId("a.properties");
            body.setContent("password=new-secret-value");
            body.setBaseMd5("d41d8cd98f00b204e9800998ecf8427e");

            ResponseEntity<Result<InfrastructureConfigPublishResult>> response =
                    controller.publish(body, request());

            assertSame(outcome, response.getBody().getData());
            verify(service).publish(body);
            ArgumentCaptor<String> captor = ArgumentCaptor.forClass(String.class);
            verify(enrichment, org.mockito.Mockito.atLeastOnce()).setResource(captor.capture());
            for (String resource : captor.getAllValues()) {
                assertTrue(resource.contains("CONFIG_PUBLISH"), "审计串应标记动作类型");
                assertFalse(resource.contains("new-secret-value"),
                        "发布内容可能就是新口令本身，绝不进审计串");
                assertFalse(resource.contains("d41d8cd98f00b204e9800998ecf8427e"),
                        "baseMd5 不进审计串（可被用于内容指纹比对）");
            }
        }

        @Test
        void publishRejectsBlankRequiredFieldsAsBadRequest() {
            InfrastructureConfigPublishRequest body = new InfrastructureConfigPublishRequest();
            body.setNamespaceId("n-qa");
            body.setDataId("a.properties");
            body.setContent("k=v");
            body.setBaseMd5("   ");
            assertThrows(BizException.class, () -> controller.publish(body, request()));
            assertThrows(BizException.class, () -> controller.publish(null, request()));
        }

        /** 独立于生产实现的 MD5（hex 小写）：ETag 断言不能用被测代码自己算的值自证。 */
        private static String md5Hex(String value) {
            try {
                byte[] bytes = java.security.MessageDigest.getInstance("MD5")
                        .digest(value.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                StringBuilder result = new StringBuilder(bytes.length * 2);
                for (byte item : bytes) {
                    result.append(Character.forDigit((item >>> 4) & 0x0f, 16));
                    result.append(Character.forDigit(item & 0x0f, 16));
                }
                return result.toString();
            } catch (java.security.NoSuchAlgorithmException ex) {
                throw new IllegalStateException(ex);
            }
        }

        private static HttpServletRequest request() {
            HttpServletRequest request = mock(HttpServletRequest.class);
            when(request.getParameterMap())
                    .thenReturn(Collections.<String, String[]>emptyMap());
            return request;
        }
    }


    // ──── InfrastructureResourceLocatorAnalyticsControllerTest ────

    /**
     * 2026-11-21 波7 K4：资源中心分析端点族（instance-type-matrix / adoption-audit）
     * 的控制器契约——权限点、no-store、Result 包装、GET search 的 sourceIds 白名单。
     * 本仓库无 MockMvc 设施（全模块零引用），沿用本套件惯例：mock request 直接调方法。
     */
    static class InfrastructureResourceLocatorAnalyticsControllerTest {

        private final InfrastructureResourceLocatorService service =
                mock(InfrastructureResourceLocatorService.class);
        private final InfrastructureAuditDigestService digestService =
                mock(InfrastructureAuditDigestService.class);
        private final InfrastructureResourceScanScheduler scanScheduler =
                mock(InfrastructureResourceScanScheduler.class);
        private final InfrastructureAuditEnrichment enrichment =
                mock(InfrastructureAuditEnrichment.class);
        private final InfrastructureResourceLocatorController controller =
                new InfrastructureResourceLocatorController(
                        service, digestService, scanScheduler, enrichment);

        @Test
        void sourcesExposeRefreshPolicySoStaleDataIsExplainable() {
            // 用户问「为什么 QUEUE/连接 不自动更新」——答案在配置（stale-refresh 默认关）。
            // /sources 必须能回答，否则只能翻日志。
            io.github.dengmeiluan.infra.config.InfrastructureModuleProperties props =
                    new io.github.dengmeiluan.infra.config.InfrastructureModuleProperties();
            props.getResourceCatalog().setStaleRefreshEnabled(false);
            props.getResourceCatalog().setStaleRefreshOlderThanSeconds(3600);
            org.springframework.beans.factory.support.DefaultListableBeanFactory factory =
                    new org.springframework.beans.factory.support.DefaultListableBeanFactory();
            factory.registerSingleton("props", props);
            InfrastructureResourceLocatorController withProps =
                    new InfrastructureResourceLocatorController(
                            service, digestService, scanScheduler, enrichment,
                            new io.github.dengmeiluan.infra.catalog.InfrastructureRefreshPolicyView(
                                    factory.getBeanProvider(
                                            io.github.dengmeiluan.infra.config
                                                    .InfrastructureModuleProperties.class)));
            when(service.sources(any())).thenReturn(Collections.emptyList());

            java.util.Map<String, Object> body = withProps.sources(request()).getBody().getData();

            assertTrue(body.containsKey("sources"));
            @SuppressWarnings("unchecked")
            java.util.Map<String, Object> policy =
                    (java.util.Map<String, Object>) body.get("refreshPolicy");
            assertNotNull(policy, "必须下发 refreshPolicy");
            assertEquals(Boolean.TRUE, policy.get("known"));
            assertEquals(Boolean.FALSE, policy.get("staleRefreshEnabled"));
            assertEquals(3600, policy.get("staleRefreshOlderThanSeconds"));
            assertNotNull(policy.get("hint"), "关闭自动重扫时必须给出可执行提示");
            // 关闭态必须点明「只在手动刷新时更新」，否则用户会以为坏了
            assertTrue(String.valueOf(policy.get("hint")).contains("自动重扫已关闭"));
        }

        @Test
        void sourcesReportPolicyUnknownWhenPropertiesAbsent() {
            // 4 参构造（单测/单源部署路径）：不能谎报 true/false
            when(service.sources(any())).thenReturn(Collections.emptyList());
            java.util.Map<String, Object> body = controller.sources(request()).getBody().getData();
            @SuppressWarnings("unchecked")
            java.util.Map<String, Object> policy =
                    (java.util.Map<String, Object>) body.get("refreshPolicy");
            assertEquals(Boolean.FALSE, policy.get("known"));
            assertEquals(null, policy.get("staleRefreshEnabled"));
        }

        @Test
        void analyticsEndpointsAreGetAndViewAuthorityOnly() throws Exception {
            RequestMapping classMapping =
                    InfrastructureResourceLocatorController.class.getAnnotation(RequestMapping.class);
            assertNotNull(classMapping);
            assertEquals("/api/infrastructure/resource-locator", classMapping.value()[0]);

            Method matrix = InfrastructureResourceLocatorController.class
                    .getDeclaredMethod("instanceTypeMatrix", HttpServletRequest.class);
            // 2026-11-22 翻页补缺：adoption-audit 加 offset 入参（int 首参 + request）
            Method audit = InfrastructureResourceLocatorController.class
                    .getDeclaredMethod("adoptionAudit",
                            int.class, HttpServletRequest.class);
            for (Method method : Arrays.asList(matrix, audit)) {
                assertNotNull(method.getAnnotation(GetMapping.class),
                        method.getName() + " 必须是 GET（只读分析端点）");
                PreAuthorize guard = method.getAnnotation(PreAuthorize.class);
                assertNotNull(guard, method.getName() + " 缺少权限注解");
                // 新统计只挂 view（沿 statsAggregate 判例）——不得引入 config/refresh 权限
                assertEquals("hasAuthority('infra:resource-locator:view')", guard.value(),
                        method.getName() + " 权限点必须恰为 view 单权限");
            }
        }

        @Test
        void matrixEndpointWrapsResultNoStoreAndAuditsCellCount() {
            InfrastructureInstanceTypeMatrixVO vo = new InfrastructureInstanceTypeMatrixVO();
            vo.setCells(Collections.<InfrastructureInstanceTypeMatrixVO.Cell>emptyList());
            vo.setInstanceCount(0);
            vo.setTypeCount(0);
            vo.setGeneratedAtEpochMs(1L);
            when(service.instanceTypeMatrix(any())).thenReturn(vo);

            ResponseEntity<Result<InfrastructureInstanceTypeMatrixVO>> response =
                    controller.instanceTypeMatrix(request());

            assertSame(vo, response.getBody().getData());
            assertEquals("no-store", response.getHeaders().getCacheControl());
            verify(enrichment).setOutcomeCounts(0, 0, 0, 0);
            verify(enrichment, org.mockito.Mockito.atLeastOnce())
                    .setResource(org.mockito.ArgumentMatchers.contains("INSTANCE_TYPE_MATRIX"));
        }

        @Test
        void adoptionEndpointWrapsResultNoStoreAndAuditsGroupCount() {
            InfrastructureAdoptionAuditVO vo = new InfrastructureAdoptionAuditVO();
            vo.setAdoptedGroups(Collections.<InfrastructureAdoptionAuditVO.AdoptedGroup>emptyList());
            vo.setOrphanSuspects(Collections.<InfrastructureAdoptionAuditVO.OrphanSuspect>emptyList());
            vo.setTruncated(false);
            vo.setGeneratedAtEpochMs(1L);
            when(service.adoptionAudit(
                    org.mockito.ArgumentMatchers.anyInt(), any())).thenReturn(vo);

            ResponseEntity<Result<InfrastructureAdoptionAuditVO>> response =
                    controller.adoptionAudit(0, request());

            assertSame(vo, response.getBody().getData());
            assertEquals("no-store", response.getHeaders().getCacheControl());
            verify(enrichment, org.mockito.Mockito.atLeastOnce())
                    .setResource(org.mockito.ArgumentMatchers.contains("ADOPTION_AUDIT"));
            // 2026-11-22 翻页补缺：offset 透传到服务层（审计链路带 offset 归因）
            controller.adoptionAudit(200, request());
            org.mockito.Mockito.verify(service).adoptionAudit(
                    org.mockito.ArgumentMatchers.eq(200),
                    org.mockito.ArgumentMatchers.any());
        }

        /**
         * sourceIds 是 2026-11-21 真接线的过滤参数：GET 侧 requireOnly 白名单必须
         * 收录（漏登记=前端传参直接 400，功能不可用）；未知参数仍被拒（白名单本身
         * 没有放开）。POST 侧 @RequestBody 不走该守卫。
         * 2026-11-21 波9 W-J3：locationHealth（位置健康过滤）同判例收录。
         */
        @Test
        void searchGetWhitelistAcceptsSourceIdsAndStillRejectsUnknownFields() {
            when(digestService.digestKeyword(any())).thenReturn("kw=digest");
            when(service.search(any(InfrastructureResourceQuery.class), any()))
                    .thenReturn(new PageResult<>(0L, Collections.emptyList()));

            // sourceIds 在白名单内：放行并透传到服务层
            controller.search(new InfrastructureResourceQuery(), request("sourceIds"));

            verify(service).search(any(InfrastructureResourceQuery.class), any());
            // locationHealth（波9 位置健康过滤）同白名单收录：放行透传
            controller.search(new InfrastructureResourceQuery(), request("locationHealth"));
            verify(service, org.mockito.Mockito.times(2))
                    .search(any(InfrastructureResourceQuery.class), any());
            // 白名单外的参数仍拒绝（守卫没有被放开）
            assertThrows(InfrastructureCatalogException.class,
                    () -> controller.search(new InfrastructureResourceQuery(), request("bogus")),
                    "未知参数必须被 requireOnly 拒绝");
        }

        private static HttpServletRequest request(String... params) {
            HttpServletRequest request = mock(HttpServletRequest.class);
            Map<String, String[]> parameterMap = new LinkedHashMap<>();
            for (String param : params) {
                parameterMap.put(param, new String[] {"value"});
            }
            when(request.getParameterMap()).thenReturn(parameterMap);
            return request;
        }
    }


    // ──── WebContractsTest ────

    /**
     * **web 域契约测试合集**（2026-11-16 合并）。
     *
     * 由 2 个单类合并：
     *   - InfrastructurePlatformLinkControllerAuditTest
     *   - InfrastructureUserRecentControllerTest
     *
     * 合并方式：@Test 方法原样搬入（方法名已验证唯一）+ import 求并集。断言未改。
     */
    static class WebContractsTest {

        @Test
            void safeAuditValueNeutralizesDelimitersAndControlChars() {
                assertEquals("foo_status_FORGED",
                        InfrastructurePlatformLinkController.safeAuditValue("foo;status=FORGED"));
                assertEquals("a_b_c_d_e",
                        InfrastructurePlatformLinkController.safeAuditValue("a\rb\nc;d=e"));
                assertEquals("", InfrastructurePlatformLinkController.safeAuditValue(null));
            }
        @Test
            void safeAuditValueKeepsLegitGroupNamesReadable() {
                assertEquals("hermes", InfrastructurePlatformLinkController.safeAuditValue("hermes"));
                assertEquals("代码扫描-内网",
                        InfrastructurePlatformLinkController.safeAuditValue("代码扫描-内网"));
            }
        @Test
            void listDelegatesToService() {
                InfrastructureUserRecentService service = mock(InfrastructureUserRecentService.class);
                when(service.listRecent()).thenReturn(Collections.emptyList());
                assertEquals(0, new InfrastructureUserRecentController(service).list()
                        .getBody().getData().size());
                verify(service).listRecent();
            }
        @Test
            void recordPassesThroughResultWithoutThrowing() {
                InfrastructureUserRecentService service = mock(InfrastructureUserRecentService.class);
                when(service.record(anyString(), anyString())).thenReturn(false);
                // 未登记类型：service 挡住并返回 false，控制器透传 false 而非 4xx/5xx
                assertFalse(new InfrastructureUserRecentController(service)
                        .record("unknownType", "key").getBody().getData());
                verify(service).record("unknownType", "key");
            }
    }

}
