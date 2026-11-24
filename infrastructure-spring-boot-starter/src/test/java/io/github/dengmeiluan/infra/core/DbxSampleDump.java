package io.github.dengmeiluan.infra.core;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionVO;

import java.io.File;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 真机验证用的样例导出（2026-11-24）：用**产品导出的同一条代码路径**产出 JSON 文件，
 * 交给真实的 DBX（Web / MCP）导入验证。仅测试源集，不随主代码发布。
 *
 * 用法：java -cp target/classes;target/test-classes;<deps> ...DbxSampleDump <out.json>
 */
public final class DbxSampleDump {

    private DbxSampleDump() {
    }

    private static Map<String, String> endpoint(String host, String port, String database, String username) {
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("host", host);
        fields.put("port", port);
        fields.put("username", username);
        if (database != null) {
            fields.put("database", database);
        }
        return fields;
    }

    private static InfrastructureConnectionVO conn(String id, String name, String product,
                                                   String environment, Map<String, String> detail) {
        return InfrastructureConnectionVO.builder()
                .connectionId(id)
                .displayName(name)
                .productType(product)
                .environment(environment)
                .detailFields(detail)
                .build();
    }

    public static void main(String[] args) throws Exception {
        String out = args.length > 0 ? args[0] : "dbx-connections.sample.json";
        InfrastructureDbxConfigExporter.ExportResult result = InfrastructureDbxConfigExporter.export(
                Arrays.asList(
                        // 同端点跨环境 → 应合并成一条 [PROD/TEST]，生产只读
                        conn("c-order-prod", "订单库", "MYSQL", "prod",
                                endpoint("10.20.30.40", "3306", "order_db", "order_app")),
                        conn("c-order-test", "订单库", "POLARDB_MYSQL", "test",
                                endpoint("10.20.30.40", "3306", "order_db", "order_app")),
                        // 纯测试 Redis：不得只读
                        conn("c-cache-test", "会话缓存", "REDIS", "test",
                                endpoint("10.20.31.5", "6379", null, "")),
                        // Kafka：mq + external_config
                        conn("c-mq-test", "事件总线", "KAFKA", "test",
                                endpoint("10.20.32.9", "9092", null, "")),
                        // 应如实跳过：RabbitMQ 缺管理端口
                        conn("c-rmq-test", "RabbitMQ", "RABBITMQ", "test",
                                endpoint("10.20.33.1", "5672", null, "guest"))),
                null);
        new ObjectMapper().writerWithDefaultPrettyPrinter().writeValue(new File(out), result);
        System.out.println("written " + out
                + " connections=" + result.getConnections().size()
                + " skipped=" + result.getSkipped().size());
    }
}
