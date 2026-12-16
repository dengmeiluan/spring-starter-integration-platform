package io.github.dengmeiluan.infra.scanner;

import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogErrorCode;
import org.junit.jupiter.api.Test;

import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.sql.SQLException;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * SQL 连接异常分档门禁（2026-11-29）。
 *
 * <p>锁住「可达但连不上」与「不可达」的分界：
 * <ul>
 *   <li>连接阶段失败（connect timed out / Connection refused / UnknownHost）→ 不可达；</li>
 *   <li>TCP 已连上但协议握手/读取超时（Read timed out）→ **可达但连不上**
 *       （READONLY_VERIFICATION_FAILED → 验证器译 PERMISSION_LIMITED）。</li>
 * </ul>
 *
 * <p>生产实证：mysql_inter_conn(qa) 为 {@code SocketTimeoutException: Read timed out}
 * 且宿主 /dev/tcp 端口连通；同配置 uat 为 {@code connect timed out} 且 TCP 不通。
 * 此前两者同译 SOURCE_UNREACHABLE，把 qa 错标成不可达。
 */
class DatabaseConnectionFailureCodeTest {

    private static SQLException withCause(String sqlState, Throwable cause) {
        return new SQLException("Communications link failure", sqlState, cause);
    }

    @Test
    void readTimeoutAfterConnectIsNotUnreachable() {
        assertEquals(InfrastructureCatalogErrorCode.READONLY_VERIFICATION_FAILED,
                InfrastructureDatabaseResourceScanner.connectionFailureCode(
                        withCause("08S01", new SocketTimeoutException("Read timed out"))),
                "端口已应答、等握手包读超时 = 可达但连不上，不能译成不可达");
    }

    @Test
    void connectTimeoutIsUnreachable() {
        assertEquals(InfrastructureCatalogErrorCode.SOURCE_UNREACHABLE,
                InfrastructureDatabaseResourceScanner.connectionFailureCode(
                        withCause("08S01", new SocketTimeoutException("connect timed out"))),
                "连接阶段就超时 = 真不可达");
    }

    @Test
    void refusedAndUnknownHostAreUnreachable() {
        assertEquals(InfrastructureCatalogErrorCode.SOURCE_UNREACHABLE,
                InfrastructureDatabaseResourceScanner.connectionFailureCode(
                        withCause("08S01", new ConnectException("Connection refused"))));
        assertEquals(InfrastructureCatalogErrorCode.SOURCE_UNREACHABLE,
                InfrastructureDatabaseResourceScanner.connectionFailureCode(
                        withCause("08S01", new UnknownHostException("no-such-host"))));
    }

    @Test
    void deepCauseChainStillFindsReadTimeout() {
        Throwable deep = new RuntimeException("wrapper",
                new IllegalStateException("layer",
                        new SocketTimeoutException("Read timed out")));
        assertEquals(InfrastructureCatalogErrorCode.READONLY_VERIFICATION_FAILED,
                InfrastructureDatabaseResourceScanner.connectionFailureCode(
                        withCause("08S01", deep)),
                "原因链深层是读超时，仍应按可达但连不上处理");
    }

    @Test
    void bareConnectionFailureWithoutCauseStaysUnreachable() {
        // 保守判据:没说清原因的 08* 仍按网络不可达处理（不制造新误判）
        assertEquals(InfrastructureCatalogErrorCode.SOURCE_UNREACHABLE,
                InfrastructureDatabaseResourceScanner.connectionFailureCode(
                        new SQLException("Communications link failure", "08S01", 0)),
                "裸 08S01 无原因链 → 维持不可达");
    }

    @Test
    void nonConnectionSqlStateStaysCredentialFailure() {
        assertEquals(InfrastructureCatalogErrorCode.READONLY_VERIFICATION_FAILED,
                InfrastructureDatabaseResourceScanner.connectionFailureCode(
                        new SQLException("Access denied", "28000")),
                "非 08* 的认证类失败维持只读验证失败");
    }
}
