package io.github.dengmeiluan.infra.web;

import io.github.dengmeiluan.infra.core.InfrastructureUserRecentService;
import java.util.Collections;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * **web 域契约测试合集**（2026-11-16 合并）。
 *
 * 由 2 个单类合并：
 *   - InfrastructurePlatformLinkControllerAuditTest
 *   - InfrastructureUserRecentControllerTest
 *
 * 合并方式：@Test 方法原样搬入（方法名已验证唯一）+ import 求并集。断言未改。
 */
class WebContractsTest {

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
