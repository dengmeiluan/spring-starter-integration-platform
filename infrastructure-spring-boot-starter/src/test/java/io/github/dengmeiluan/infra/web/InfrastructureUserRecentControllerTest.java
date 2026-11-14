package io.github.dengmeiluan.infra.web;

import io.github.dengmeiluan.infra.core.InfrastructureUserRecentService;
import org.junit.jupiter.api.Test;

import java.util.Collections;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Plan2-C3：「最近使用」HTTP 面的薄控制器契约——list 直通 service、record 只透传
 * 布尔结果（service 刻意吞异常的裁定：副作用埋点无资格让主操作 500）。
 */
class InfrastructureUserRecentControllerTest {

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
