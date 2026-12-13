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

    @Test
    void prodPrioritizesRoUserAndRoPasswdAndNeverFallsBackToRwUser() {
        InfrastructureConnectionService service = Mockito.mock(InfrastructureConnectionService.class);
        Map<String, String> dualDetail = new HashMap<>();
        dualDetail.put("host", "10.0.0.21");
        dualDetail.put("roHost", "10.0.0.22");
        dualDetail.put("roPort", "3308");
        dualDetail.put("roUser", "polar_ro");
        dualDetail.put("rwUser", "polar_rw");
        Mockito.when(service.list(ArgumentMatchers.any(InfrastructureConnectionQuery.class)))
                .thenReturn(listVO(mysqlConn("prod", dualDetail)));
        Mockito.when(service.reveal("conn-prod", "ro_passwd")).thenReturn(secret("ro-only-pass"));
        Mockito.when(service.reveal("conn-prod", "password")).thenReturn(secret("rw-pass-must-not-leak"));

        MysqlConnectionSyncService sync = new MysqlConnectionSyncService(provider(service), noAutomation());
        MysqlConnectionSyncItem item = sync.resolve(CONN_NAME, "prod");
        assertEquals("10.0.0.22", item.getHost());
        assertEquals("3308", item.getPort());
        assertEquals("polar_ro", item.getUsername());
        assertEquals("ro-only-pass", item.getPassword());
        Mockito.verify(service, Mockito.never()).reveal(ArgumentMatchers.anyString(), ArgumentMatchers.eq("password"));
    }

    @Test
    void prodRefusesRwUserOnlyWithoutRoCredentials() {
        InfrastructureConnectionService service = Mockito.mock(InfrastructureConnectionService.class);
        Map<String, String> rwOnly = new HashMap<>();
        rwOnly.put("host", "10.0.0.21");
        rwOnly.put("rwUser", "polar_rw_admin");
        Mockito.when(service.list(ArgumentMatchers.any(InfrastructureConnectionQuery.class)))
                .thenReturn(listVO(mysqlConn("prod", rwOnly)));

        MysqlConnectionSyncService sync = new MysqlConnectionSyncService(provider(service), noAutomation());
        BizException ex = assertThrows(BizException.class, () -> sync.resolve(CONN_NAME, "prod"));
        assertTrue(ex.getMessage().contains("rwUser"));
        Mockito.verify(service, Mockito.never()).reveal(ArgumentMatchers.anyString(), ArgumentMatchers.anyString());
    }

    @Test
    void prodRefusesProvenReadWriteEvenWithRoUser() {
        InfrastructureConnectionService service = Mockito.mock(InfrastructureConnectionService.class);
        Map<String, String> detail = new HashMap<>();
        detail.put("host", "10.0.0.21");
        detail.put("roUser", "ro_fake");
        InfrastructureConnectionVO provenRw = InfrastructureConnectionVO.builder()
                .connectionId("conn-prod")
                .dataId(CONN_NAME)
                .displayName(CONN_NAME)
                .environment("prod")
                .secretState(SecretState.AVAILABLE)
                .permissionProofStatus("PROVEN_READ_WRITE")
                .detailFields(detail)
                .build();
        Mockito.when(service.list(ArgumentMatchers.any(InfrastructureConnectionQuery.class)))
                .thenReturn(listVO(provenRw));

        MysqlConnectionSyncService sync = new MysqlConnectionSyncService(provider(service), noAutomation());
        BizException ex = assertThrows(BizException.class, () -> sync.resolve(CONN_NAME, "prod"));
        assertTrue(ex.getMessage().contains("PROVEN_READ_WRITE"));
        Mockito.verify(service, Mockito.never()).reveal(ArgumentMatchers.anyString(), ArgumentMatchers.anyString());
    }

    @Test
    void prodRefusesNonReadOnlyUsernameWithoutProofButAllowsProvenObserveOnly() {
        InfrastructureConnectionService service = Mockito.mock(InfrastructureConnectionService.class);
        Map<String, String> writeNamed = new HashMap<>();
        writeNamed.put("host", "10.0.0.21");
        writeNamed.put("username", "app_writer");

        // 1) 无只读证明且非只读命名的账号 -> 生产拒绝
        Mockito.when(service.list(ArgumentMatchers.any(InfrastructureConnectionQuery.class)))
                .thenReturn(listVO(mysqlConn("prod", writeNamed)));
        MysqlConnectionSyncService sync = new MysqlConnectionSyncService(provider(service), noAutomation());
        assertThrows(BizException.class, () -> sync.resolve(CONN_NAME, "prod"));

        // 2) 具备有效只读证明 PROVEN_OBSERVE_ONLY -> 放行且优先 ro_passwd
        InfrastructureConnectionVO provenRo = InfrastructureConnectionVO.builder()
                .connectionId("conn-prod")
                .dataId(CONN_NAME)
                .displayName(CONN_NAME)
                .environment("prod")
                .secretState(SecretState.AVAILABLE)
                .permissionProofStatus("PROVEN_OBSERVE_ONLY")
                .detailFields(writeNamed)
                .build();
        Mockito.when(service.list(ArgumentMatchers.any(InfrastructureConnectionQuery.class)))
                .thenReturn(listVO(provenRo));
        Mockito.when(service.reveal("conn-prod", "ro_passwd")).thenReturn(secret("proven-ro-pass"));
        MysqlConnectionSyncItem item = sync.resolve(CONN_NAME, "prod");
        assertEquals("app_writer", item.getUsername());
        assertEquals("proven-ro-pass", item.getPassword());
    }

    @Test
    void stripsEmbeddedPortFromRoHostAndJdbcUrlToPreventDoublePortCommunicationsException() {
        InfrastructureConnectionService service = Mockito.mock(InfrastructureConnectionService.class);
        Map<String, String> uatDetail = new HashMap<>();
        uatDetail.put("roHost", "pc-uf6ege2ca34ul92n0.rwlb.rds.aliyuncs.com:3306");
        uatDetail.put("roUser", "ops_readonly");
        uatDetail.put("credentialMode", "READ_ONLY_PREFIX");

        Map<String, String> prodDetail = new HashMap<>();
        prodDetail.put("roHost", "jdbc:mysql://pe-uf6fd75b6h3wqed71.rwlb.rds.aliyuncs.com:3308/commodity_futures_apollo?useSSL=false");
        prodDetail.put("roUser", "ops_readonly");
        prodDetail.put("credentialMode", "READ_ONLY_PREFIX");

        InfrastructureConnectionVO uatConn = InfrastructureConnectionVO.builder()
                .connectionId("conn-uat")
                .dataId("polar_multiasset_conn.properties")
                .displayName(CONN_NAME)
                .environment("uat")
                .endpointSummary("pc-uf6ege2ca34ul92n0.rwlb.rds.aliyuncs.com:3306")
                .secretState(SecretState.AVAILABLE)
                .detailFields(uatDetail)
                .build();
        InfrastructureConnectionVO prodConn = InfrastructureConnectionVO.builder()
                .connectionId("conn-prod")
                .dataId("polar_multiasset_conn.properties")
                .displayName(CONN_NAME)
                .environment("prod")
                .endpointSummary("pe-uf6fd75b6h3wqed71.rwlb.rds.aliyuncs.com:3306")
                .secretState(SecretState.AVAILABLE)
                .permissionProofStatus("PROVEN_OBSERVE_ONLY")
                .detailFields(prodDetail)
                .build();

        Mockito.when(service.list(ArgumentMatchers.any(InfrastructureConnectionQuery.class)))
                .thenReturn(listVO(uatConn, prodConn));
        Mockito.when(service.reveal("conn-uat", "ro_passwd")).thenReturn(secret("uat-ro-pass"));
        Mockito.when(service.reveal("conn-prod", "ro_passwd")).thenReturn(secret("prod-ro-pass"));

        MysqlConnectionSyncService sync = new MysqlConnectionSyncService(provider(service), noAutomation());

        MysqlConnectionSyncItem uatItem = sync.resolve(CONN_NAME, "uat");
        assertEquals("pc-uf6ege2ca34ul92n0.rwlb.rds.aliyuncs.com", uatItem.getHost());
        assertEquals("3306", uatItem.getPort());
        assertEquals("ops_readonly", uatItem.getUsername());
        assertEquals("uat-ro-pass", uatItem.getPassword());

        MysqlConnectionSyncItem prodItem = sync.resolve(CONN_NAME, "prod");
        assertEquals("pe-uf6fd75b6h3wqed71.rwlb.rds.aliyuncs.com", prodItem.getHost());
        assertEquals("3308", prodItem.getPort());
        assertEquals("ops_readonly", prodItem.getUsername());
        assertEquals("prod-ro-pass", prodItem.getPassword());
    }

    @Test
    void nonProdDirectAutomationSkipsUiRevealForWritableOrProvenRwAndUsesUiRevealForAllowedReadOnly() {
        InfrastructureConnectionService service = Mockito.mock(InfrastructureConnectionService.class);
        io.github.dengmeiluan.infra.core.InfrastructureAutomationSecretAccess automation =
                Mockito.mock(io.github.dengmeiluan.infra.core.InfrastructureAutomationSecretAccess.class);
        @SuppressWarnings("unchecked")
        ObjectProvider<io.github.dengmeiluan.infra.core.InfrastructureAutomationSecretAccess> autoProvider =
                Mockito.mock(ObjectProvider.class);
        Mockito.when(autoProvider.getIfAvailable()).thenReturn(automation);

        // 1) qa 含 roUser 且非 PROVEN_READ_WRITE 且 allowedRevealFields 含 ro_passwd -> 走 UI reveal()
        Map<String, String> roDetail = new HashMap<>();
        roDetail.put("host", "10.0.0.31");
        roDetail.put("roUser", "qa_ro");
        InfrastructureConnectionVO qaRoAllowed = InfrastructureConnectionVO.builder()
                .connectionId("conn-qa-ro")
                .dataId("qa_ro_db")
                .displayName("qa_ro_db")
                .environment("qa")
                .secretState(SecretState.AVAILABLE)
                .allowedRevealFields(Collections.singletonList("ro_passwd"))
                .detailFields(roDetail)
                .build();

        // 2) qa 名含 roUser 但被实证 PROVEN_READ_WRITE 且 allowedRevealFields 为空 -> 直走 automation，0 次 UI reveal()
        InfrastructureConnectionVO qaProvenRw = InfrastructureConnectionVO.builder()
                .connectionId("conn-qa-rw-proof")
                .dataId("qa_rw_proof_db")
                .displayName("qa_rw_proof_db")
                .environment("qa")
                .secretState(SecretState.AVAILABLE)
                .permissionProofStatus("PROVEN_READ_WRITE")
                .allowedRevealFields(Collections.emptyList())
                .detailFields(roDetail)
                .build();

        // 3) uat 无 roUser 仅可写账号 -> 直走 automation，0 次 UI reveal()
        Map<String, String> rwDetail = new HashMap<>();
        rwDetail.put("host", "10.0.0.32");
        rwDetail.put("username", "uat_writer");
        InfrastructureConnectionVO uatWritable = InfrastructureConnectionVO.builder()
                .connectionId("conn-uat-rw")
                .dataId("uat_rw_db")
                .displayName("uat_rw_db")
                .environment("uat")
                .secretState(SecretState.AVAILABLE)
                .allowedRevealFields(Collections.emptyList())
                .detailFields(rwDetail)
                .build();

        Mockito.when(service.list(ArgumentMatchers.any(InfrastructureConnectionQuery.class)))
                .thenReturn(listVO(qaRoAllowed, qaProvenRw, uatWritable));
        Mockito.when(service.reveal("conn-qa-ro", "ro_passwd")).thenReturn(secret("ui-ro-pass"));
        Mockito.when(automation.revealForAutomation("conn-qa-rw-proof", "ro_passwd")).thenReturn(secret("auto-rw-proof-pass"));
        Mockito.when(automation.revealForAutomation("conn-uat-rw", "password")).thenReturn(secret("auto-uat-pass"));

        MysqlConnectionSyncService sync = new MysqlConnectionSyncService(provider(service), autoProvider);

        assertEquals("ui-ro-pass", sync.resolve("qa_ro_db", "qa").getPassword());
        assertEquals("auto-rw-proof-pass", sync.resolve("qa_rw_proof_db", "qa").getPassword());
        assertEquals("auto-uat-pass", sync.resolve("uat_rw_db", "uat").getPassword());

        Mockito.verify(service).reveal("conn-qa-ro", "ro_passwd");
        Mockito.verify(service, Mockito.never()).reveal(ArgumentMatchers.eq("conn-qa-rw-proof"), ArgumentMatchers.anyString());
        Mockito.verify(service, Mockito.never()).reveal(ArgumentMatchers.eq("conn-uat-rw"), ArgumentMatchers.anyString());
    }
}
