package io.github.dengmeiluan.infra.aliyun;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 云监控队列指标归并（2026-11-30 E 项）：每个队列取时间戳最新的一条，缺 queueName 的行跳过。
 */
class AliyunCmsQueueMetricsClientTest {

    private static Map<String, Object> point(String queue, long ts, String valueKey, Object value) {
        Map<String, Object> p = new LinkedHashMap<String, Object>();
        p.put("timestamp", ts);
        p.put("queueName", queue);
        p.put(valueKey, value);
        return p;
    }

    @Test
    void keepsLatestTimestampPerQueue() {
        List<Map<String, Object>> points = new ArrayList<Map<String, Object>>();
        points.add(point("q1", 1000L, "Maximum", 5));
        points.add(point("q1", 3000L, "Maximum", 9));
        points.add(point("q1", 2000L, "Maximum", 7));
        points.add(point("q2", 2000L, "Maximum", 1));
        Map<String, Map<String, Object>> latest = AliyunCmsQueueMetricsClient.latestByQueue(points, "Maximum");
        assertEquals(2, latest.size());
        assertEquals(9, ((Number) latest.get("q1").get("value")).intValue());
        assertEquals(3000L, ((Number) latest.get("q1").get("timestamp")).longValue());
        assertEquals(1, ((Number) latest.get("q2").get("value")).intValue());
    }

    @Test
    void skipsRowsWithoutQueueNameAndKeepsValueKey() {
        List<Map<String, Object>> points = new ArrayList<Map<String, Object>>();
        points.add(point(null, 1000L, "Value", 3));
        points.add(point("", 1000L, "Value", 4));
        points.add(point("q3", 1500L, "Value", 0));
        Map<String, Map<String, Object>> latest = AliyunCmsQueueMetricsClient.latestByQueue(points, "Value");
        assertEquals(1, latest.size());
        assertTrue(latest.containsKey("q3"));
        assertEquals(0, ((Number) latest.get("q3").get("value")).intValue());
    }
}
