package io.github.dengmeiluan.infra.aliyun;

import io.github.dengmeiluan.infra.core.InfrastructureCancelContext;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/**
 * 阿里云 OpenAPI 的最小 HTTP 读客户端（2026-11-27）。
 *
 * <p>只做 GET；连接 4s、读 8s 有界；响应体按 UTF-8 返回原文（解析交给调用方）。
 * 失败只带 HTTP 状态与响应体前 300 字符，<b>绝不回显 Authorization 头或任何签名材料</b>。</p>
 */
public final class AliyunOpenApiHttpClient {

    private static final int CONNECT_TIMEOUT_MS = 4000;
    private static final int READ_TIMEOUT_MS = 8000;

    public String get(String url, Map<String, String> headers) throws IOException {
        InfrastructureCancelContext.checkCancelled();
        int connectTimeout = InfrastructureCancelContext.boundTimeoutMillis(CONNECT_TIMEOUT_MS);
        int readTimeout = InfrastructureCancelContext.boundTimeoutMillis(READ_TIMEOUT_MS);
        HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
        try (InfrastructureCancelContext.Scope ignored = InfrastructureCancelContext.registerHttpConnection(connection)) {
            connection.setConnectTimeout(connectTimeout);
            connection.setReadTimeout(readTimeout);
            connection.setRequestMethod("GET");
            connection.setRequestProperty("Accept", "application/json");
            if (headers != null) {
                for (Map.Entry<String, String> entry : headers.entrySet()) {
                    connection.setRequestProperty(entry.getKey(), entry.getValue());
                }
            }
            int status = connection.getResponseCode();
            InputStream stream = status >= 400 ? connection.getErrorStream() : connection.getInputStream();
            String body = readFully(stream);
            if (status >= 400) {
                throw new IOException("aliyun-openapi HTTP " + status + ": " + abbreviate(body));
            }
            return body;
        } finally {
            connection.disconnect();
        }
    }

    private static String readFully(InputStream stream) throws IOException {
        if (stream == null) {
            return "";
        }
        try {
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            byte[] chunk = new byte[4096];
            int read;
            while ((read = stream.read(chunk)) >= 0) {
                InfrastructureCancelContext.checkCancelled();
                buffer.write(chunk, 0, read);
            }
            return new String(buffer.toByteArray(), StandardCharsets.UTF_8);
        } finally {
            stream.close();
        }
    }

    private static String abbreviate(String body) {
        if (body == null) {
            return "";
        }
        return body.length() <= 300 ? body : body.substring(0, 300) + "…";
    }
}
