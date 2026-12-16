package io.github.dengmeiluan.infra.aliyun;

import java.io.UnsupportedEncodingException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Map;
import java.util.TreeMap;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * 阿里云 OpenAPI 两种签名的纯函数实现（2026-11-27，零第三方依赖）。
 *
 * <p>为什么自带签名而不引入 SDK：包体越小越好，且这两个产品的读路径只需要
 * 「签名 + GET + 解析 JSON」，SDK 引入了完整 Tea 运行时与重试栈。签名算法的
 * 对拍向量来自独立实现（scripts 侧 Node 同一算法），Java 侧用固定输入钉住，
 * 任何一侧改动都会红。</p>
 *
 * <p><b>安全纪律</b>：本类所有方法只接收 secret 用于本地 HMAC，绝不打印、绝不
 * 放进异常消息；输出只有 URL/header 与响应体。</p>
 */
public final class AliyunOpenApiSigners {

    private AliyunOpenApiSigners() {
    }

    /** RFC3986 百分号编码：大写十六进制、空格 %20、不转 ~。 */
    public static String percentEncode(String value) {
        if (value == null) {
            return "";
        }
        try {
            return URLEncoder.encode(value, "UTF-8")
                    .replace("+", "%20")
                    .replace("*", "%2A")
                    .replace("%7E", "~")
                    .replace("!", "%21")
                    .replace("'", "%27")
                    .replace("(", "%28")
                    .replace(")", "%29");
        } catch (UnsupportedEncodingException e) {
            throw new IllegalStateException(e);
        }
    }

    /** RPC 风格（V1）规范化查询串：键排序、键值都百分号编码。 */
    public static String rpcCanonicalQuery(Map<String, String> params) {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> entry : new TreeMap<String, String>(params).entrySet()) {
            if (sb.length() > 0) {
                sb.append('&');
            }
            sb.append(percentEncode(entry.getKey())).append('=').append(percentEncode(entry.getValue()));
        }
        return sb.toString();
    }

    /**
     * RPC 风格（V1）签名：base64(HMAC-SHA1(secret+"&", method + "&" + enc("/") + "&" + enc(canonicalQuery)))。
     * {@code params} 不得包含 Signature。
     */
    public static String rpcV1Signature(String accessKeySecret, String method, Map<String, String> params) {
        String canonical = rpcCanonicalQuery(params);
        String stringToSign = method + "&" + percentEncode("/") + "&" + percentEncode(canonical);
        return base64HmacSha1(accessKeySecret + "&", stringToSign);
    }

    /**
     * ACS3（V3，ROA）签名：hex(HMAC-SHA256(secret, "ACS3-HMAC-SHA256\n" + hex(sha256(canonicalRequest))))。
     * canonicalRequest 由 {@link #acs3CanonicalRequest} 产出。
     */
    public static String acs3Signature(String accessKeySecret, String canonicalRequest) {
        String hashed = sha256Hex(canonicalRequest.getBytes(StandardCharsets.UTF_8));
        String stringToSign = "ACS3-HMAC-SHA256\n" + hashed;
        return hex(hmac("HmacSHA256", accessKeySecret, stringToSign));
    }

    /**
     * ACS3 规范化请求：
     * METHOD \n path \n canonicalQuery \n canonicalHeaders \n signedHeaders \n hashedPayload。
     * {@code signedHeadersSorted} 必须是 host 起头、含 x-acs-* 的排序列表；值按头名小写取。
     */
    public static String acs3CanonicalRequest(String method, String path, String canonicalQuery,
                                              Map<String, String> headers, String hashedPayload) {
        TreeMap<String, String> sorted = new TreeMap<String, String>();
        for (Map.Entry<String, String> entry : headers.entrySet()) {
            sorted.put(entry.getKey().toLowerCase(), entry.getValue() == null ? "" : entry.getValue().trim());
        }
        StringBuilder headerBlock = new StringBuilder();
        StringBuilder signedNames = new StringBuilder();
        for (Map.Entry<String, String> entry : sorted.entrySet()) {
            headerBlock.append(entry.getKey()).append(':').append(entry.getValue()).append('\n');
            if (signedNames.length() > 0) {
                signedNames.append(';');
            }
            signedNames.append(entry.getKey());
        }
        return method + "\n" + path + "\n" + canonicalQuery + "\n" + headerBlock + "\n"
                + signedNames + "\n" + hashedPayload;
    }

    public static String sha256Hex(byte[] payload) {
        try {
            return hex(java.security.MessageDigest.getInstance("SHA-256").digest(payload));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String base64HmacSha1(String secret, String data) {
        byte[] digest = hmac("HmacSHA1", secret, data);
        return java.util.Base64.getEncoder().encodeToString(digest);
    }

    private static byte[] hmac(String algorithm, String secret, String data) {
        try {
            Mac mac = Mac.getInstance(algorithm);
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), algorithm));
            return mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String hex(byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            sb.append(String.format("%02x", b & 0xFF));
        }
        return sb.toString();
    }
}
