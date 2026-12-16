package io.github.dengmeiluan.infra.web;

import io.github.dengmeiluan.infra.common.Result;
import io.github.dengmeiluan.infra.catalog.InfrastructureAccessScope;
import io.github.dengmeiluan.infra.catalog.InfrastructureAuditDigestService;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogException;
import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceScanScheduler;
import io.github.dengmeiluan.infra.core.InfrastructureResourceLocatorService;
import io.github.dengmeiluan.infra.dto.InfrastructureResourceNoteSaveRequest;
import io.github.dengmeiluan.infra.spi.InfrastructureAuditEnrichment;
import io.github.dengmeiluan.infra.vo.InfrastructureCatalogStatsVO;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceNoteVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceSuggestVO;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;

import jakarta.servlet.http.HttpServletRequest;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 2026-11-22 V21：资源 owner/备注端点（GET/PUT note）+ suggest 结构化收窄的控制器契约。
 * 本仓库无 MockMvc 设施（全模块零引用），沿用套件惯例：注解层反射断言、行为层直调
 * 方法（WebControllerTests#InfrastructureResourceLocatorAnalyticsControllerTest 同款）。
 *
 * <p>🔴 <b>PUT 的权限串必须与 verify 逐字相同（反射读出，不抄字面量）</b>：备注编辑
 * 是对目录展示面的配置性写入，与 verify/live-search 同族（view + config 双权）。两处
 * 漂移就出现「能校验连接却不能写备注」或反向的「只读账号能改目录标注」——前者是
 * 功能坏死，后者是越权面。</p>
 */
public class InfrastructureResourceNoteEndpointTests {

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

    // ------------------------------------------------------------ 权限坐标

    @Test
    public void putNoteRequiresExactlyTheVerifyFamilyAuthority() throws Exception {
        String verifyAuthority = preAuthorizeOf(
                InfrastructureResourceLocatorController.class.getMethod(
                        "verify",
                        io.github.dengmeiluan.infra.dto.InfrastructureResourceVerifyRequest.class));
        assertTrue(verifyAuthority.contains("infra:resource-locator:view")
                        && verifyAuthority.contains("infra:resource-locator:config"),
                "verify 端点的权限串变了，本类的前提需要重新审：" + verifyAuthority);

        assertEquals(verifyAuthority, preAuthorizeOf(handlerNamed("putNote")),
                "PUT note 的权限串与 verify 不再逐字一致——写权语义漂移"
                        + "（能校验连接却不能写备注，或反向：只读账号能改目录标注）");
    }

    @Test
    public void getNoteRequiresExactlyTheDetailViewAuthority() throws Exception {
        String detailAuthority = preAuthorizeOf(
                InfrastructureResourceLocatorController.class.getMethod(
                        "detail", String.class, HttpServletRequest.class));
        assertEquals(detailAuthority, preAuthorizeOf(handlerNamed("getNote")),
                "GET note 的权限串与 detail 不再一致——读门禁漂移"
                        + "（能看详情却读不了标注，或反向：详情读不到的人能探测标注）");
    }

    @Test
    public void noteEndpointsHaveExpectedHttpVerbsAndPath() throws Exception {
        assertNotNull(handlerNamed("getNote").getAnnotation(GetMapping.class),
                "getNote 必须是 GET");
        assertEquals("/note", handlerNamed("getNote")
                .getAnnotation(GetMapping.class).value()[0]);
        assertNotNull(handlerNamed("putNote").getAnnotation(PutMapping.class),
                "putNote 必须是 PUT（upsert 语义，目标由 URL 指定）");
        assertEquals("/note", handlerNamed("putNote")
                .getAnnotation(PutMapping.class).value()[0]);
    }

    /**
     * 🔴 <b>请求体上没有任何字段能携带操作人</b>：updated_by 只来自安全上下文。
     * SaveRequest 若出现 operator/updatedBy/user 类字段，就给了调用方自称谁写的口子
     * （SavedViewControllerTest#noEndpointAcceptsAnIdentityCarryingParameter 同判例，
     * 那边查参数名，这边查 body 字段——note 的身份不在 URL 参数上在 body 上）。
     */
    @Test
    public void saveRequestBodyCannotCarryOperatorIdentity() {
        for (Field field : InfrastructureResourceNoteSaveRequest.class.getDeclaredFields()) {
            String lower = field.getName().toLowerCase(Locale.ROOT);
            assertTrue(!lower.contains("operator") && !lower.contains("updatedby")
                            && !lower.contains("user"),
                    "SaveRequest 出现了可携带身份的字段 " + field.getName()
                            + " —— updated_by 只能来自安全上下文");
        }
    }

    // ------------------------------------------------------------ 行为层（直调）

    @Test
    public void getNoteDelegatesToServiceWithNoStore() {
        when(digestService.digestKeyword(any())).thenReturn("rk=digest");
        InfrastructureResourceNoteVO vo = new InfrastructureResourceNoteVO(
                "key", "张三", "备注", "op", null);
        when(service.getNote(eq("key"), any())).thenReturn(vo);

        ResponseEntity<Result<InfrastructureResourceNoteVO>> response =
                controller.getNote("key", request("resourceKey"));

        assertSame(vo, response.getBody().getData());
        assertEquals("no-store", response.getHeaders().getCacheControl());
        verify(enrichment, atLeastOnce()).setResource(contains("NOTE_GET"));
    }

    @Test
    public void putNoteForwardsResourceKeyAndBodyToService() {
        when(digestService.digestKeyword(any())).thenReturn("rk=digest");
        InfrastructureResourceNoteVO vo = new InfrastructureResourceNoteVO(
                "key", "张三", "备注", "op", null);
        when(service.upsertNote(eq("key"), eq("张三"), eq("备注"), any())).thenReturn(vo);
        InfrastructureResourceNoteSaveRequest body = new InfrastructureResourceNoteSaveRequest();
        body.setOwnerName("张三");
        body.setNote("备注");

        ResponseEntity<Result<InfrastructureResourceNoteVO>> response =
                controller.putNote("key", body, request("resourceKey"));

        assertSame(vo, response.getBody().getData());
        assertEquals("no-store", response.getHeaders().getCacheControl());
        verify(service).upsertNote(eq("key"), eq("张三"), eq("备注"),
                any(InfrastructureAccessScope.class));
        verify(enrichment, atLeastOnce()).setResource(contains("NOTE_PUT"));
    }

    /** requireOnly 白名单：resourceKey 收录；未知参数仍拒（守卫没放开）。 */
    @Test
    public void noteEndpointsRejectUnknownQueryFields() {
        when(digestService.digestKeyword(any())).thenReturn("rk=digest");
        when(service.getNote(any(), any())).thenReturn(new InfrastructureResourceNoteVO(
                "key", null, null, null, null));

        assertThrows(InfrastructureCatalogException.class,
                () -> controller.getNote("key", request("bogus")),
                "GET note 的白名单外参数必须被拒");

        when(service.upsertNote(any(), any(), any(), any())).thenReturn(
                new InfrastructureResourceNoteVO("key", null, null, null, null));
        assertThrows(InfrastructureCatalogException.class,
                () -> controller.putNote("key", new InfrastructureResourceNoteSaveRequest(),
                        request("ownerName")),
                "PUT note 只认 resourceKey 参数，body 走 @RequestBody 不进白名单——"
                        + "ownerName 出现在 query 上必须被拒");
    }

    // ------------------------------------------------------------ suggest 收窄

    /**
     * suggest 白名单收录 environments/productTypes（漏登记=前端传参直接 400，功能
     * 不可用）；未知参数仍拒（searchGetWhitelistAcceptsSourceIds 同判例）。
     */
    @Test
    public void suggestWhitelistAcceptsStructuredFiltersAndStillRejectsUnknownFields() {
        when(digestService.digestKeyword(any())).thenReturn("kw=digest");
        when(service.suggest(any(), any(), any(), anyInt(), any()))
                .thenReturn(Collections.emptyList());

        controller.suggest("orders", 8,
                Collections.singletonList("uat"),
                Collections.singletonList(InfrastructureProductType.KAFKA),
                request("keyword", "limit", "environments", "productTypes"));

        verify(service).suggest(eq("orders"),
                eq(Collections.singletonList("uat")),
                eq(Collections.singletonList(InfrastructureProductType.KAFKA)),
                eq(8), any());
        // 缺省两参（向后兼容形态）：null 透传服务层
        controller.suggest("orders", 8, null, null,
                request("keyword", "limit"));
        verify(service).suggest(eq("orders"), isNull(), isNull(), eq(8), any());
        // 白名单外的参数仍拒绝
        assertThrows(InfrastructureCatalogException.class,
                () -> controller.suggest("orders", 8, null, null, request("keyword", "bogus")),
                "suggest 白名单没有放开：未知参数必须被拒");
    }

    /** suggest 返回 VO 列表 + no-store + 审计带 scope（environments/products 进审计串）。 */
    @Test
    public void suggestAuditsStructuredScope() {
        when(digestService.digestKeyword(any())).thenReturn("kw=digest");
        when(service.suggest(any(), any(), any(), anyInt(), any()))
                .thenReturn(Collections.<InfrastructureResourceSuggestVO>emptyList());

        controller.suggest("orders", 8,
                Arrays.asList("qa", "uat"), null,
                request("keyword", "limit", "environments"));

        verify(enrichment, atLeastOnce()).setResource(contains("environments=qa,uat"));
    }

    // ------------------------------------------------------------------ 工具

    private Method handlerNamed(String name) {
        for (Method method : InfrastructureResourceLocatorController.class.getDeclaredMethods()) {
            if (method.getName().equals(name)) {
                return method;
            }
        }
        throw new IllegalStateException("handler 不存在：" + name);
    }

    private String preAuthorizeOf(Method method) {
        PreAuthorize guard = method.getAnnotation(PreAuthorize.class);
        assertNotNull(guard, method.getName() + " 缺少权限注解——裸端点");
        return guard.value();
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

    // 类级路径契约：note 端点挂在资源定位器域路径下
    @Test
    public void controllerKeepsResourceLocatorBasePath() {
        RequestMapping mapping =
                InfrastructureResourceLocatorController.class.getAnnotation(RequestMapping.class);
        assertNotNull(mapping);
        assertEquals("/api/infrastructure/resource-locator", mapping.value()[0]);
    }

    @Test
    public void catalogStatsSendsEtagAndHonorsIfNoneMatch() {
        when(service.catalogStats(any())).thenReturn(new InfrastructureCatalogStatsVO());
        MockHttpServletRequest request = new MockHttpServletRequest();
        ResponseEntity<?> first = controller.catalogStats(request, null);
        assertEquals(200, first.getStatusCodeValue());
        String etag = first.getHeaders().getETag();
        assertTrue(etag != null && etag.startsWith("\""), "catalog-stats 未下发 ETag");
        assertTrue(String.valueOf(first.getHeaders().getCacheControl()).contains("max-age=30"),
                "catalog-stats 未下发 30s 私有缓存：" + first.getHeaders().getCacheControl());

        ResponseEntity<?> second = controller.catalogStats(request, etag);
        assertEquals(304, second.getStatusCodeValue(), "If-None-Match 命中时未回 304");
    }
}
