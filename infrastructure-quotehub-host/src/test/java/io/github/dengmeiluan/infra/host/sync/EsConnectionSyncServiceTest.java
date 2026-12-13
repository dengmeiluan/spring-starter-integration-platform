package io.github.dengmeiluan.infra.host.sync;

import io.github.dengmeiluan.infra.common.BizException;
import io.github.dengmeiluan.infra.core.InfrastructureAutomationSecretAccess;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionService;
import io.github.dengmeiluan.infra.dto.InfrastructureConnectionQuery;
import io.github.dengmeiluan.infra.model.SecretState;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionListVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionVO;
import io.github.dengmeiluan.infra.vo.InfrastructureSecretVO;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;
import org.mockito.Mockito;
import org.springframework.beans.factory.ObjectProvider;

import java.time.Instant;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Task 5（W4）：EsConnectionSyncService 直连自动化凭据通道，0 次调用人类 UI reveal()，消除假告警风暴。
 */
class EsConnectionSyncServiceTest {

    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> providerOf(T instance) {
        ObjectProvider<T> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(instance);
        return provider;
    }

    private static InfrastructureConnectionVO esConn(String id, String env, SecretState state) {
        return InfrastructureConnectionVO.builder()
                .connectionId(id)
                .displayName("es-" + id)
                .productType("ELASTICSEARCH")
                .environment(env)
                .principalSummary("elastic")
                .endpointSummary("http://10.0.0.5:9200")
                .detailFields(Collections.singletonMap("uris", "http://10.0.0.5:9200"))
                .secretState(state)
                .build();
    }

    private static InfrastructureSecretVO secret(String val) {
        return new InfrastructureSecretVO(val, Instant.now().plusSeconds(30));
    }

    @Test
    void callsAutomationDirectlyWithZeroUiRevealCalls() {
        InfrastructureConnectionService connectionService = mock(InfrastructureConnectionService.class);
        InfrastructureAutomationSecretAccess automation = mock(InfrastructureAutomationSecretAccess.class);
        when(connectionService.list(ArgumentMatchers.any(InfrastructureConnectionQuery.class)))
                .thenReturn(new InfrastructureConnectionListVO(
                        Arrays.asList(
                                esConn("es-qa-1", "qa", SecretState.AVAILABLE),
                                esConn("es-prod-2", "prod", SecretState.AVAILABLE)),
                        null, null, null, false));
        when(automation.revealForAutomation("es-qa-1", "password")).thenReturn(secret("qa-es-pass"));
        when(automation.revealForAutomation("es-prod-2", "password")).thenThrow(new BizException("no password"));
        when(automation.revealForAutomation("es-prod-2", "apiKey")).thenReturn(secret("prod-es-apikey"));

        EsConnectionSyncService sync = new EsConnectionSyncService(
                providerOf(connectionService), providerOf(automation));
        List<EsConnectionSyncItem> items = sync.listEsConnections();

        assertEquals(2, items.size());
        assertEquals("qa-es-pass", items.get(0).getPassword());
        assertEquals("BASIC", items.get(0).getAuthType());
        assertNull(items.get(0).getSkipReason());

        assertEquals("prod-es-apikey", items.get(1).getPassword());
        assertEquals("API_KEY", items.get(1).getAuthType());
        assertNull(items.get(1).getSkipReason());

        verify(connectionService, never()).reveal(anyString(), anyString());
    }

    @Test
    void returnsClearSkipReasonWhenAutomationNotWiredWithZeroUiRevealCalls() {
        InfrastructureConnectionService connectionService = mock(InfrastructureConnectionService.class);
        when(connectionService.list(ArgumentMatchers.any(InfrastructureConnectionQuery.class)))
                .thenReturn(new InfrastructureConnectionListVO(
                        Collections.singletonList(esConn("es-qa-1", "qa", SecretState.AVAILABLE)),
                        null, null, null, false));

        EsConnectionSyncService sync = new EsConnectionSyncService(
                providerOf(connectionService), providerOf((InfrastructureAutomationSecretAccess) null));
        List<EsConnectionSyncItem> items = sync.listEsConnections();

        assertEquals(1, items.size());
        assertEquals("自动化凭据通道未装配", items.get(0).getSkipReason());
        assertNull(items.get(0).getPassword());
        verify(connectionService, never()).reveal(anyString(), anyString());
    }
}
