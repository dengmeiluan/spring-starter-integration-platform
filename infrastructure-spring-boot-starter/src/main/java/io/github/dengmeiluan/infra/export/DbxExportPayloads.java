package io.github.dengmeiluan.infra.export;

import io.github.dengmeiluan.infra.core.InfrastructureDbxConfigExporter;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * DBX 导出载荷的统一出参（2026-11-24）：REST 与 MCP 同形。
 *
 * <p>为什么包一层而不是直接序列化 {@link InfrastructureDbxConfigExporter.ExportResult}：
 * 授权收紧后，调用方必须能一眼看出「这份文件是全量还是只有测试域、被省略了多少生产行」。
 * 这些元数据不能只写在提示文案里——机器读文件，人也读文件，两处都该看见。
 * DBX 侧只认 {@code format/connections}，多余键它忽略（真机 0.6.73 已验证）。
 */
public final class DbxExportPayloads {

    private DbxExportPayloads() {
    }

    public static Map<String, Object> payload(InfrastructureDbxConfigExporter.ExportResult result,
                                              String scope, int omittedProduction, String note) {
        Map<String, Object> map = new LinkedHashMap<String, Object>();
        map.put("format", result.getFormat());
        map.put("connections", result.getConnections());
        map.put("skipped", result.getSkipped());
        map.put("generatedAt", result.getGeneratedAt());
        map.put("scope", scope);
        map.put("omittedProduction", omittedProduction);
        if (note != null && !note.trim().isEmpty()) {
            map.put("note", note);
        }
        return map;
    }
}
