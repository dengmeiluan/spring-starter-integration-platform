package io.github.dengmeiluan.infra.config;

import java.sql.SQLException;

/**
 * 启动期数据面连通性判定（2026-11-26 生产事故判例）。
 *
 * <p>事故：QA PolarDB 在存储楔死期间「TCP 可连、握手后半程 EOF」——Flyway 与
 * pg_search 探针的 {@code getConnection()} 抛 {@code PSQLException: I/O error
 * occurred while sending to the backend}。两处都把「此刻连不上」当成「配置错了/扩展
 * 没装」直接判启动失败，整站（含与 PG 无关的门户）随之不可用。
 *
 * <p>本类只回答一个问题：<b>这次失败是不是「数据库此刻连不上/被断开」</b>。
 * 是 → 调用方可降级（跳过迁移/探针，后台补跑）而不阻断启动；否 → 仍按原语义
 * fail-fast（如 checksum 冲突、扩展缺失、SQL 语法错误）。
 *
 * <p>判据双轨：SQLState {@code 08xxx}（连接异常族）/ {@code 57P01-03}（管理员关停/恢复中），
 * 以及驱动报文（PG JDBC 的 I/O error/EOF、连接拒绝、尝试失败）。只认字面量，不做网络探测。
 */
public final class InfrastructureConnectivityFailures {

    private InfrastructureConnectivityFailures() {
    }

    public static boolean isConnectivity(Throwable failure) {
        Throwable cursor = failure;
        for (int depth = 0; cursor != null && depth < 12; depth++) {
            if (cursor instanceof SQLException) {
                String state = ((SQLException) cursor).getSQLState();
                if (state != null
                        && (state.startsWith("08")
                            || "57P01".equals(state) || "57P02".equals(state)
                            || "57P03".equals(state)
                            // 2026-11-26 事故补丁：库端 statement_timeout（5s）对目录读
                            // （pg_extension）先于驱动 I/O 报错——同样是「这个库此刻读不动」。
                            || "57014".equals(state))) {
                    return true;
                }
            }
            String message = cursor.getMessage();
            if (message != null
                    && (message.contains("I/O error occurred")
                        || message.contains("Connection refused")
                        || message.contains("EOFException")
                        || message.contains("The connection attempt failed")
                        || message.contains("Connection is not available")
                        || message.contains("Read timed out")
                        || message.contains("connection has been closed")
                        || message.contains("terminating connection due to administrator")
                        || message.contains("canceling statement due to statement timeout")
                        || message.contains("statement timeout"))) {
                return true;
            }
            Throwable cause = cursor.getCause();
            if (cause == cursor) {
                break;
            }
            cursor = cause;
        }
        return false;
    }
}
