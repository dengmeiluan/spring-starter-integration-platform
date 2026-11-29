package io.github.dengmeiluan.infra.cloud;

import org.junit.Test;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * 判据自证：腾讯云错误体没有顶层 code，真实形状是
 * {@code {"Response":{"Error":{...}}}}，且被 {@code cloud.query} 包在 {@code result} 键下一层。
 * 线上曾把该形状记成 available:true（假成功），这里用生产实采样本钉死。
 */
public class InfrastructureResourceCloudDetailServiceTest {

    private static Map<String, Object> queryOf(Object payload) {
        Map<String, Object> query = new LinkedHashMap<String, Object>();
        query.put("available", Boolean.TRUE);
        query.put("result", payload);
        return query;
    }

    private static Map<String, Object> map(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<String, Object>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            m.put(String.valueOf(kv[i]), kv[i + 1]);
        }
        return m;
    }

    @Test
    public void tencentErrorNestedUnderResultIsDetected() {
        Map<String, Object> error = map("Code", "InvalidParameterValue",
                "Message", "The value specified in `X-TC-Region` is invalid");
        Map<String, Object> payload = map("Response", map("Error", error, "RequestId", "req-1"));
        assertTrue(InfrastructureResourceCloudDetailService.hasErrorEnvelope(queryOf(payload)));
    }

    @Test
    public void tencentErrorAtTopLevelIsDetected() {
        Map<String, Object> payload = map("Response", map("Error", map("Code", "AuthFailure")));
        assertTrue(InfrastructureResourceCloudDetailService.hasErrorEnvelope(payload));
    }

    @Test
    public void tencentSuccessIsNotError() {
        Map<String, Object> payload = map("Response", map("RequestId", "req-2",
                "Data", map("ConsumerLag", 37, "Tps", 22)));
        assertFalse(InfrastructureResourceCloudDetailService.hasErrorEnvelope(queryOf(payload)));
    }

    @Test
    public void aliyunSuccessWithErrorKeyColumnIsNotError() {
        Map<String, Object> payload = map("Code", "OK",
                "Data", map("List", Arrays.asList(map("Topic", "t1"))));
        assertFalse(InfrastructureResourceCloudDetailService.hasErrorEnvelope(queryOf(payload)));
    }

    @Test
    public void aliyunTopLevelErrorMapIsDetected() {
        Map<String, Object> payload = map("Error", map("Code", "InvalidAccessKeyId"));
        assertTrue(InfrastructureResourceCloudDetailService.hasErrorEnvelope(payload));
    }

    @Test
    public void emptyOrNullPayloadIsNotError() {
        assertFalse(InfrastructureResourceCloudDetailService.hasErrorEnvelope(null));
        assertFalse(InfrastructureResourceCloudDetailService.hasErrorEnvelope(new LinkedHashMap<String, Object>()));
        List<Object> listPayload = Arrays.<Object>asList(map("Topic", "t1"));
        Map<String, Object> query = new LinkedHashMap<String, Object>();
        query.put("result", listPayload);
        assertFalse(InfrastructureResourceCloudDetailService.hasErrorEnvelope(query));
    }

    @Test
    public void consumerGroupDoesNotInventTopicFromGroupName() {
        // 2026-11-29 产线：组名当 topic → GetConsumerGroupLag 静默 totalLag=0。
        org.junit.Assert.assertNull(InfrastructureResourceCloudDetailService.resolveTopic(
                "CONSUMER_GROUP", null, "grp-x", null));
        org.junit.Assert.assertNull(InfrastructureResourceCloudDetailService.resolveTopic(
                "CONSUMER_GROUP", "  ", "grp-x", "grp-x"));
        org.junit.Assert.assertEquals("t1",
                InfrastructureResourceCloudDetailService.resolveTopic(
                        "CONSUMER_GROUP", "t1", "grp-x", null));
        org.junit.Assert.assertEquals("phys-topic",
                InfrastructureResourceCloudDetailService.resolveTopic(
                        "TOPIC", null, "logical-topic", "phys-topic"));
        org.junit.Assert.assertEquals("logical-topic",
                InfrastructureResourceCloudDetailService.resolveTopic(
                        "TOPIC", null, "logical-topic", " "));
    }
}
