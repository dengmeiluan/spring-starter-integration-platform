package io.github.dengmeiluan.infra.tencent;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 腾讯云 TC3 签名对拍（2026-11-27）。固定输入下的期望值来自独立 Node 实现。
 */
class TencentOpenApiSignersTest {

    private static final long TS = 1795750000L; // 2026-11-27 UTC
    private static final String PAYLOAD = "{\"Limit\":10,\"Offset\":0}";
    private static final String ACTION = "DescribeInstanceList";
    private static final String HOST = "trocket.tencentcloudapi.com";

    @Test
    void canonicalAndSignatureMatchCrossImplementationVector() {
        String canonical = TencentOpenApiSigners.canonicalRequest(HOST, ACTION, PAYLOAD);
        assertTrue(canonical.startsWith("POST\n/\n\ncontent-type:application/json; charset=utf-8\nhost:" + HOST + "\nx-tc-action:describeinstancelist\n\ncontent-type;host;x-tc-action\n"));
        assertEquals("92f4d89ce30c29c516d6ace335c92766a3d6a2b7c8da90d0a6f922e860f4c662",
                TencentOpenApiSigners.sha256Hex(canonical.getBytes(StandardCharsets.UTF_8)));
        assertEquals("119294a6870f3bd9c19ee9e2e2a7ef63f7b7f749430f9025c34440fd7cd42d1a",
                TencentOpenApiSigners.signature("test-sk", "trocket", HOST, TS, ACTION, PAYLOAD));
    }

    @Test
    void authorizationHeaderShapeAndNoSecretLeak() {
        String auth = TencentOpenApiSigners.authorization("test-ak", "test-sk", "trocket", HOST, TS, ACTION, PAYLOAD);
        assertTrue(auth.startsWith("TC3-HMAC-SHA256 Credential=test-ak/2026-11-27/trocket/tc3_request, SignedHeaders=content-type;host;x-tc-action, Signature="));
        assertFalse(auth.contains("test-sk"));
    }

    @Test
    void serviceFactoryEndpoints() {
        assertEquals("trocket.tencentcloudapi.com",
                TencentOpenApiClient.trocket("ak", "sk", "ap-shanghai").host());
        assertEquals("trabbit.tencentcloudapi.com",
                TencentOpenApiClient.trabbit("ak", "sk", "ap-shanghai").host());
        assertEquals("ckafka.tencentcloudapi.com",
                TencentOpenApiClient.ckafka("ak", "sk", "ap-shanghai").host());
    }
}
