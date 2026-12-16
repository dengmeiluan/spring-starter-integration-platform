package io.github.dengmeiluan.infra.tencent;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * 腾讯云 API 3.0（TC3-HMAC-SHA256）签名（2026-11-27，零第三方依赖）。
 *
 * <p>对拍向量由独立实现（Node 同算法）以固定输入产出；任何一侧漂移都会红。
 * 只读用途：TROCKET / trabbit / ckafka 的 Describe* 查询。secret 仅本地参与 HMAC，
 * 不进任何日志与异常消息。</p>
 */
public final class TencentOpenApiSigners {

    private static final String CONTENT_TYPE = "application/json; charset=utf-8";

    private TencentOpenApiSigners() {
    }

    public static String contentType() {
        return CONTENT_TYPE;
    }

    /** 规范化请求串（POST / 空查询 / content-type;host）。 */
    public static String canonicalRequest(String host, String action, String payload) {
        String hashedPayload = sha256Hex(payload.getBytes(StandardCharsets.UTF_8));
        return "POST" + "\n"
                + "/" + "\n"
                + "" + "\n"
                + "content-type:" + CONTENT_TYPE + "\n"
                + "host:" + host + "\n"
                + "x-tc-action:" + action.toLowerCase() + "\n"
                + "" + "\n"
                + "content-type;host;x-tc-action" + "\n"
                + hashedPayload;
    }

    public static String signature(String secretKey, String service, String host,
                                   long timestampSeconds, String action, String payload) {
        String date = ZonedDateTime.ofInstant(
                java.time.Instant.ofEpochSecond(timestampSeconds), ZoneOffset.UTC).toLocalDate().toString();
        String stringToSign = "TC3-HMAC-SHA256" + "\n"
                + timestampSeconds + "\n"
                + date + "/" + service + "/tc3_request" + "\n"
                + sha256Hex(canonicalRequest(host, action, payload).getBytes(StandardCharsets.UTF_8));
        byte[] secretDate = hmac(("TC3" + secretKey).getBytes(StandardCharsets.UTF_8), date);
        byte[] secretService = hmac(secretDate, service);
        byte[] secretSigning = hmac(secretService, "tc3_request");
        return hex(hmac(secretSigning, stringToSign));
    }

    public static String authorization(String secretId, String secretKey, String service, String host,
                                       long timestampSeconds, String action, String payload) {
        String date = ZonedDateTime.ofInstant(
                java.time.Instant.ofEpochSecond(timestampSeconds), ZoneOffset.UTC).toLocalDate().toString();
        return "TC3-HMAC-SHA256 Credential=" + secretId + "/" + date + "/" + service + "/tc3_request, "
                + "SignedHeaders=content-type;host;x-tc-action, "
                + "Signature=" + signature(secretKey, service, host, timestampSeconds, action, payload);
    }

    public static String sha256Hex(byte[] payload) {
        try {
            return hex(java.security.MessageDigest.getInstance("SHA-256").digest(payload));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private static byte[] hmac(byte[] key, String data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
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
