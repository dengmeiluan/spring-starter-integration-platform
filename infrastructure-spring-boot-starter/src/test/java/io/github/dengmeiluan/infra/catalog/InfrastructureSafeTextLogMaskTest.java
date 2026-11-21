package io.github.dengmeiluan.infra.catalog;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * 2026-11-21 波10 R182：日志文案兜底打码（{@code maskCredentialShaped}）。
 *
 * <p>日志族（扫描协调器/数据库扫描器/配置中心服务）的 WARN/ERROR 文案此前直接拼
 * {@code ex.getMessage()}——MySQL 的 {@code Access denied for user 'app'@'10.x'
 * (using password: YES)}、Nacos SDK 报文（serverAddr/userName 坐标）整条进日志。
 * 堆栈本身无凭据（保留 throwable 参数不动），**文案才有**——本 helper 把呈凭据形态的
 * 文案整值 {@code ***}，普通报文（Connection refused 等）原样保留排障价值。</p>
 */
class InfrastructureSafeTextLogMaskTest {

    @Test
    void mysqlAccessDeniedTextIsMaskedAsCredentialShaped() {
        assertEquals("***", InfrastructureSafeText.maskCredentialShaped(
                "Access denied for user 'app'@'10.1.2.3' (using password: YES)"),
                "MySQL 拒绝形态（账号/来源 IP/using password）整值打码——文案才有凭据，堆栈没有");
    }

    @Test
    void keyValueCredentialFormsAreMasked() {
        assertEquals("***", InfrastructureSafeText.maskCredentialShaped(
                "ErrCode:403, ErrMsg:user not found, userName:nacos"),
                "user: value 坐标形态命中");
        assertEquals("***", InfrastructureSafeText.maskCredentialShaped(
                "connect failed: password=Hunter2"),
                "password= 形态命中");
    }

    @Test
    void plainOperationalMessagesStayReadable() {
        assertEquals("Connection refused: connect/10.2.3.4:8848",
                InfrastructureSafeText.maskCredentialShaped("Connection refused: connect/10.2.3.4:8848"),
                "普通网络报文原样保留——打码只兜凭据形态，不毁排障价值");
        assertEquals("Read timeout",
                InfrastructureSafeText.maskCredentialShaped("Read timeout"));
        assertEquals("scan budget exceeded: 1000 items",
                InfrastructureSafeText.maskCredentialShaped("scan budget exceeded: 1000 items"));
    }

    @Test
    void nullAndEmptyPassThroughUntouched() {
        assertNull(InfrastructureSafeText.maskCredentialShaped(null), "null 安全");
        assertEquals("", InfrastructureSafeText.maskCredentialShaped(""));
    }
}
