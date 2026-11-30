package io.github.dengmeiluan.infra.host.sync;

import io.github.dengmeiluan.infra.common.BizException;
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

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * MYSQL 连接解析口径：同名连接必须按环境标签区分；解密字段按 MYSQL 解析形态级联。
 * 该口径与主站 {@code FuturesPublishDbAccessor.resolveConn} 一致，主站已改为调本服务。
 */
class MysqlConnectionSyncServiceTest {

    private static final String CONN_NAME = "polar_multiasset_conn";

    @SuppressWarnings("unchecked")
    private static ObjectProvider<InfrastructureConnectionService> provider(InfrastructureConnectionService service) {
        ObjectProvider<InfrastructureConnectionService> provider = Mockito.mock(ObjectProvider.class);
        Mockito.when(provider.getIfAvailable()).thenReturn(service);
        return provider;
    }

    @SuppressWarnings("unchecked")
    private static ObjectProvider<io.github.dengmeiluan.infra.core.InfrastructureAutomationSecretAccess> noAutomation() {
        ObjectProvider<io.github.dengmeiluan.infra.core.InfrastructureAutomationSecretAccess> provider =
                Mockito.mock(ObjectProvider.class);
        Mockito.when(provider.getIfAvailable()).thenReturn(null);
        return provider;
    }

    private static InfrastructureConnectionVO mysqlConn(String env, Map<String, String> detail) {
        return InfrastructureConnectionVO.builder()
                .connectionId("conn-" + env)
                .dataId(CONN_NAME)
                .displayName(CONN_NAME)
                .environment(env)
                .secretState(SecretState.AVAILABLE)
                .detailFields(detail)
                .build();
    }

    private static InfrastructureConnectionListVO listVO(InfrastructureConnectionVO... records) {
        return new InfrastructureConnectionListVO(java.util.Arrays.asList(records), null, null, null, false);
    }

    @Test
    void resolvesByEnvironmentWhenSameNameExists() {
        InfrastructureConnectionService service = Mockito.mock(InfrastructureConnectionService.class);
        Map<String, String> uatDetail = new HashMap<>();
        uatDetail.put("host", "10.0.0.11");
        uatDetail.put("port", "3307");
        uatDetail.put("username", "ro_uat");
        Map<String, String> prodDetail = new HashMap<>();
        prodDetail.put("host", "10.0.0.21");
        prodDetail.put("port", "3306");
        prodDetail.put("username", "ro_prod");
        Mockito.when(service.list(ArgumentMatchers.any(InfrastructureConnectionQuery.class)))
                .thenReturn(listVO(mysqlConn("uat", uatDetail), mysqlConn("prod", prodDetail)));
        InfrastructureSecretVO prodSecret = secret("prod-pass");
        Mockito.when(service.reveal(ArgumentMatchers.eq("conn-prod"), ArgumentMatchers.eq("password")))
                .thenReturn(prodSecret);

        MysqlConnectionSyncService sync = new MysqlConnectionSyncService(provider(service), noAutomation());
        MysqlConnectionSyncItem item = sync.resolve(CONN_NAME, "prod");
        assertEquals("conn-prod", item.getConnectionId());
        assertEquals("10.0.0.21", item.getHost());
        assertEquals("3306", item.getPort());
        assertEquals("ro_prod", item.getUsername());
        assertEquals("prod-pass", item.getPassword());
    }

    @Test
    void sameNameOtherEnvironmentFailsLoudly() {
        InfrastructureConnectionService service = Mockito.mock(InfrastructureConnectionService.class);
        Map<String, String> detail = new HashMap<>();
        detail.put("host", "10.0.0.21");
        detail.put("username", "ro_prod");
        Mockito.when(service.list(ArgumentMatchers.any(InfrastructureConnectionQuery.class)))
                .thenReturn(listVO(mysqlConn("prod", detail)));

        MysqlConnectionSyncService sync = new MysqlConnectionSyncService(provider(service), noAutomation());
        BizException error = assertThrows(BizException.class, () -> sync.resolve(CONN_NAME, "uat"));
        assertTrue(error.getMessage().contains("环境标签"));
    }

    @Test
    void fallsBackToRoPasswdWhenPasswordDenied() {
        InfrastructureConnectionService service = Mockito.mock(InfrastructureConnectionService.class);
        Map<String, String> detail = new HashMap<>();
        detail.put("host", "10.0.0.21");
        detail.put("username", "ro_prod");
        Mockito.when(service.list(ArgumentMatchers.any(InfrastructureConnectionQuery.class)))
                .thenReturn(listVO(mysqlConn("prod", detail)));
        Mockito.when(service.reveal(ArgumentMatchers.anyString(), ArgumentMatchers.eq("password")))
                .thenThrow(new BizException("denied"));
        InfrastructureSecretVO roSecret = secret("ro-pass");
        Mockito.when(service.reveal(ArgumentMatchers.anyString(), ArgumentMatchers.eq("ro_passwd")))
                .thenReturn(roSecret);

        MysqlConnectionSyncService sync = new MysqlConnectionSyncService(provider(service), noAutomation());
        assertEquals("ro-pass", sync.resolve(CONN_NAME, "prod").getPassword());
    }

    @Test
    void missingConnectionNameRejected() {
        InfrastructureConnectionService service = Mockito.mock(InfrastructureConnectionService.class);
        MysqlConnectionSyncService sync = new MysqlConnectionSyncService(provider(service), noAutomation());
        assertThrows(BizException.class, () -> sync.resolve("", "prod"));
        assertThrows(BizException.class, () -> sync.resolve(CONN_NAME, null));
        Mockito.verifyNoInteractions(service);
    }

    @Test
    void blankHostFailsWithoutLeakingCredentials() {
        InfrastructureConnectionService service = Mockito.mock(InfrastructureConnectionService.class);
        Mockito.when(service.list(ArgumentMatchers.any(InfrastructureConnectionQuery.class)))
                .thenReturn(listVO(mysqlConn("prod", Collections.<String, String>emptyMap())));
        MysqlConnectionSyncService sync = new MysqlConnectionSyncService(provider(service), noAutomation());
        BizException error = assertThrows(BizException.class, () -> sync.resolve(CONN_NAME, "prod"));
        assertTrue(error.getMessage().contains("缺少 host"));
    }

    @Test
    void toStringNeverPrintsPassword() {
        MysqlConnectionSyncItem item = new MysqlConnectionSyncItem();
        item.setConnectionId("c1");
        item.setHost("10.0.0.21");
        item.setPassword("super-secret-password");
        assertDoesNotThrow(() -> item.toString());
        assertTrue(!item.toString().contains("super-secret-password"));
    }

    /** final 类不可 Mockito.mock：走公开构造器造真实值对象。 */
    private static InfrastructureSecretVO secret(String value) {
        return new InfrastructureSecretVO(value, java.time.Instant.now().plusSeconds(30));
    }
}
