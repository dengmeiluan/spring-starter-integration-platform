package io.github.dengmeiluan.infra.aliyun;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 阿里云 OpenAPI 签名对拍（2026-11-27）。
 * 期望值由独立实现（Node 同算法）用固定输入产出，任何一侧漂移都会红。
 */
class AliyunOpenApiSignersTest {

    @Test
    void rpcV1SignatureMatchesCrossImplementationVector() {
        Map<String, String> params = new TreeMap<String, String>();
        params.put("Action", "ListInstances");
        params.put("Version", "2019-12-12");
        params.put("Format", "JSON");
        params.put("AccessKeyId", "test-ak");
        params.put("SignatureMethod", "HMAC-SHA1");
        params.put("SignatureVersion", "1.0");
        params.put("SignatureNonce", "fixed-nonce");
        params.put("Timestamp", "2026-11-27T06:30:00Z");
        params.put("PageSize", "10");
        params.put("PageNumber", "1");
        params.put("RegionId", "cn-shanghai");
        String canonical = AliyunOpenApiSigners.rpcCanonicalQuery(params);
        assertEquals("AccessKeyId=test-ak&Action=ListInstances&Format=JSON&PageNumber=1&PageSize=10"
                + "&RegionId=cn-shanghai&SignatureMethod=HMAC-SHA1&SignatureNonce=fixed-nonce"
                + "&SignatureVersion=1.0&Timestamp=2026-11-27T06%3A30%3A00Z&Version=2019-12-12", canonical);
        assertEquals("Luk4QQaCCAlTjExptoWg4G4V2XE=",
                AliyunOpenApiSigners.rpcV1Signature("test-sk", "GET", params));
    }

    @Test
    void acs3SignatureMatchesCrossImplementationVector() {
        Map<String, String> headers = new LinkedHashMap<String, String>();
        headers.put("host", "rocketmq.cn-shanghai.aliyuncs.com");
        headers.put("x-acs-version", "2022-08-01");
        headers.put("x-acs-date", "2026-11-27T06:30:00Z");
        headers.put("x-acs-signature-nonce", "fixed-nonce");
        headers.put("x-acs-content-sha256",
                "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855");
        headers.put("content-type", "application/json");
        String canonicalRequest = AliyunOpenApiSigners.acs3CanonicalRequest(
                "GET", "/instances/i-1/topics", "pageNumber=1&pageSize=10", headers,
                "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855");
        assertTrue(canonicalRequest.startsWith("GET\n/instances/i-1/topics\npageNumber=1&pageSize=10\n"));
        assertEquals("886ede1d24b5ee1bbca3d6153da0ae262845d7e4a84548ebfdf0b7a127cf18fe",
                AliyunOpenApiSigners.sha256Hex(canonicalRequest.getBytes(StandardCharsets.UTF_8)));
        assertEquals("14d4a5715f464447296639bd254038d630fcab2b7e60997c1ff287caaf96e842",
                AliyunOpenApiSigners.acs3Signature("test-sk", canonicalRequest));
    }

    @Test
    void percentEncodeIsRfc3986() {
        assertEquals("%20", AliyunOpenApiSigners.percentEncode(" "));
        assertEquals("%2A", AliyunOpenApiSigners.percentEncode("*"));
        assertEquals("~", AliyunOpenApiSigners.percentEncode("~"));
        assertEquals("%21%27%28%29", AliyunOpenApiSigners.percentEncode("!'()"));
        assertEquals("%E4%B8%AD", AliyunOpenApiSigners.percentEncode("中"));
    }

    @Test
    void signedUrlsNeverContainSecret() {
        AliyunAmqpOpenApiClient amqp = new AliyunAmqpOpenApiClient("ak", "super-secret", "cn-shanghai");
        String url = amqp.signedUrl("ListInstances", new LinkedHashMap<String, String>());
        assertFalse(url.contains("super-secret"));
        assertTrue(url.contains("Signature="));
        assertTrue(url.startsWith("https://amqp-open.cn-shanghai.aliyuncs.com/?"));
        AliyunRocketMq5OpenApiClient rocket = new AliyunRocketMq5OpenApiClient("ak", "super-secret", "cn-shanghai");
        Map<String, String> paging = new LinkedHashMap<String, String>();
        paging.put("pageNumber", "1");
        paging.put("pageSize", "10");
        String signed = rocket.signedUrl("/instances", paging);
        assertTrue(signed.startsWith("https://rocketmq.cn-shanghai.aliyuncs.com/instances?pageNumber=1&pageSize=10"));
        assertTrue(signed.contains("AUTH:ACS3-HMAC-SHA256 Credential=ak/"));
        assertFalse(signed.contains("super-secret"));
    }
}
