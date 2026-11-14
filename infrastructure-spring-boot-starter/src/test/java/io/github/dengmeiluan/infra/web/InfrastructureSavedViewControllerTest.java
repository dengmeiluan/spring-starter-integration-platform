package io.github.dengmeiluan.infra.web;

import io.github.dengmeiluan.infra.common.Result;
import io.github.dengmeiluan.infra.core.InfrastructureSavedViewCodec;
import io.github.dengmeiluan.infra.core.InfrastructureSavedViewService;
import io.github.dengmeiluan.infra.dto.InfrastructureConnectionQuery;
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
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 「常用视图」端点（Task 10 接通）。本类守的是<b>权限坐标</b>与<b>身份来路</b>，
 * 都是 grep 看不出、代码走查容易漏、出事就是信息泄露的那一类。
 *
 * <p>本仓库没有 MockMvc 设施（全模块零 {@code MockMvc} 引用），
 * 故与既有 {@code InfrastructurePlatformLinkControllerAuditTest} 同款：
 * 注解层用反射断言，行为层直接调方法。</p>
 */
class InfrastructureSavedViewControllerTest {

    private static final String CONNECTIONS = InfrastructureSavedViewCodec.SCOPE_CONNECTIONS;

    /** 三个 handler 的方法名，用反射逐个核，不硬编码注解值。 */
    private static final String[] HANDLERS = {"list", "save", "delete"};

    private final FakeMapper mapper = new FakeMapper();
    private final MutableSecurityContext security = new MutableSecurityContext();
    private final InfrastructureSavedViewController controller =
            new InfrastructureSavedViewController(
                    new InfrastructureSavedViewService(mapper, security));

    // ------------------------------------------------------------ 权限坐标

    /**
     * 🔴 <b>本任务最重要的一条守卫</b>：三个端点的权限串必须与
     * {@code InfrastructureConnectionController.list} ——「视图被套用时真正取数的
     * 那个端点」——<b>逐字相同</b>。
     *
     * <p>为什么这条耦合是「权限被回收时会不会越权」的全部答案：今天连接列表
     * <b>没有行级授权</b>（{@code InfrastructureConnectionService.list(query)} 的签名里
     * 没有用户参数），所以「权限被回收」只有一种形态——丢掉
     * {@code infra:connection:view}。两处一致，则「能存的人一定能看，
     * 不能看的人一定存不了」；两处一旦漂移，立刻出现一类用户能枚举另一类东西
     * （Task 7 记过的同款失效模式）。</p>
     *
     * <p>权限串从连接控制器<b>反射读出来</b>而不是抄一个字面量：抄的话，
     * 那边改了这边照样绿。</p>
     */
    @Test
    void everyEndpointRequiresExactlyTheAuthorityThatGuardsTheDataTheViewNarrows()
            throws Exception {
        String authorityGuardingTheData = preAuthorizeOf(
                InfrastructureConnectionController.class.getMethod(
                        "list", InfrastructureConnectionQuery.class));
        assertTrue(authorityGuardingTheData.contains("infra:connection:view"),
                "连接列表端点的权限串变了，本类的前提需要重新审：" + authorityGuardingTheData);

        for (String handler : HANDLERS) {
            assertEquals(authorityGuardingTheData, preAuthorizeOf(handlerNamed(handler)),
                    handler + " 的权限串与「视图所收窄的那份数据」的权限串不再一致 —— "
                            + "两处漂移就会出现一类用户能枚举另一类东西");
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
     * 🔴 <b>一个权限串够用，前提是今天只有一个页面域。</b>
     *
     * <p>这条断言存在的唯一目的是<b>在前提消失时变红</b>：
     * {@link InfrastructureSavedViewCodec#supportedScopes()} 一旦多出第二个域，
     * 「一刀切的单个 @PreAuthorize」立刻变成错的——那时必须改成按 scope 下推
     * （Task 8c 的形态：端点做「两权之一」的粗门禁，真正的裁剪按维度进 SQL）。</p>
     *
     * <p>写成注释是不够的，注释不会变红。</p>
     */
    @Test
    void aSingleAuthorityIsOnlyCorrectWhileThereIsExactlyOnePageDomain() {
        assertEquals(1, InfrastructureSavedViewCodec.supportedScopes().size(),
                "编解码器多出了第二个页面域，而本控制器仍然用一刀切的单个 @PreAuthorize —— "
                        + "现在必须改成按 scope 下推权限（Task 8c 的形态：端点做粗门禁，"
                        + "真正的裁剪按维度进 SQL），否则有一类页面域的视图会被无权者读写");
        assertEquals(CONNECTIONS,
                InfrastructureSavedViewCodec.supportedScopes().iterator().next());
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

    /** 三个 HTTP 动词各就各位：列表 GET、保存 POST、删除 DELETE /{id}。 */
    @Test
    void theHttpVerbsMatchWhatEachOperationActuallyDoes() throws Exception {
        assertNotNull(handlerNamed("list").getAnnotation(GetMapping.class));
        assertNotNull(handlerNamed("save").getAnnotation(PostMapping.class));
        DeleteMapping delete = handlerNamed("delete").getAnnotation(DeleteMapping.class);
        assertNotNull(delete);
        assertEquals("/{id}", delete.value()[0]);
    }

    /**
     * JSON 请求体必须被挡成 415，不能静默存下一个空视图。
     *
     * <p>保存端点没有 {@code @RequestBody}，条件按请求参数绑定。若放任
     * {@code application/json} 进来，Spring MVC 不报错、整个忽略请求体——存下的是
     * 条件为空的视图，而那恰好是合法的「全部连接」视图，事后无从发现。
     * 这是最难排查的一类失效：调用成功、数据合法、内容是错的。</p>
     *
     * <p>断言否定式 {@code consumes}：而不是正向限定 form-urlencoded——无请求体的
     * POST 通常不带 {@code Content-Type}，正向限定会把「条件全走 query string」
     * 这种完全正确的调用也挡成 415。</p>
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

    /** 视图里装的是环境、实例名这些坐标值本身，不进任何缓存。 */
    @Test
    void everyResponseIsMarkedNoStore() {
        login(7L);
        controller.save("生产异常", CONNECTIONS, queryOf("prod"));
        for (ResponseEntity<?> response : Arrays.<ResponseEntity<?>>asList(
                controller.list(CONNECTIONS),
                controller.save("生产异常", CONNECTIONS, queryOf("prod")),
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

        Result<List<InfrastructureSavedViewVO>> listed = controller.list(CONNECTIONS).getBody();
        assertNotNull(listed);
        assertEquals(1, listed.getData().size());

        Result<Boolean> deleted = controller.delete(saved.getData().getId()).getBody();
        assertNotNull(deleted);
        assertTrue(deleted.getData());
        assertTrue(controller.list(CONNECTIONS).getBody().getData().isEmpty());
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
