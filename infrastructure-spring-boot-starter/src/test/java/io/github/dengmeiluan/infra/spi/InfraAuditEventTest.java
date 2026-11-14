package io.github.dengmeiluan.infra.spi;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * 审计事件值对象契约：builder 全字段直达 getter；事件构建后不可变
 * （Builder 复用/再改不回写已构建事件）；未设置字段缺省 null/false；
 * toString 输出全字段摘要（F2 no-op DEBUG 痕迹依赖）。
 */
public class InfraAuditEventTest {

    @Test
    public void builderSetsAllNineFields() {
        InfraAuditEvent event = InfraAuditEvent.builder()
                .module("基础设施")
                .action("EXPORT")
                .userId(42L)
                .username("alice")
                .method("INTERNAL")
                .url("/api/infrastructure/connections/export")
                .success(true)
                .errorMsg("ERR_CODE")
                .resource("receipt=r1;count=5")
                .build();

        assertEquals("基础设施", event.getModule());
        assertEquals("EXPORT", event.getAction());
        assertEquals(Long.valueOf(42L), event.getUserId());
        assertEquals("alice", event.getUsername());
        assertEquals("INTERNAL", event.getMethod());
        assertEquals("/api/infrastructure/connections/export", event.getUrl());
        assertTrue(event.isSuccess());
        assertEquals("ERR_CODE", event.getErrorMsg());
        assertEquals("receipt=r1;count=5", event.getResource());
    }

    @Test
    public void builderReuseDoesNotMutateBuiltEvent() {
        InfraAuditEvent.Builder builder = InfraAuditEvent.builder()
                .module("基础设施")
                .action("ACTION_A")
                .success(true);
        InfraAuditEvent first = builder.build();

        builder.action("ACTION_B").success(false);
        InfraAuditEvent second = builder.build();

        assertEquals("已构建事件不回写：action 保持 ACTION_A", "ACTION_A", first.getAction());
        assertTrue("已构建事件不回写：success 保持 true", first.isSuccess());
        assertEquals("ACTION_B", second.getAction());
        assertFalse(second.isSuccess());
    }

    @Test
    public void unsetFieldsDefaultToNullOrFalse() {
        InfraAuditEvent event = InfraAuditEvent.builder().build();

        assertNull(event.getModule());
        assertNull(event.getAction());
        assertNull(event.getUserId());
        assertNull(event.getUsername());
        assertNull(event.getMethod());
        assertNull(event.getUrl());
        assertFalse(event.isSuccess());
        assertNull(event.getErrorMsg());
        assertNull(event.getResource());
    }

    @Test
    public void toStringContainsAllAuditFields() {
        InfraAuditEvent event = InfraAuditEvent.builder()
                .module("基础设施")
                .action("EXPORT")
                .userId(42L)
                .username("alice")
                .method("INTERNAL")
                .url("/api/infrastructure/connections/export")
                .success(true)
                .errorMsg("ERR_CODE")
                .resource("receipt=r1;count=5")
                .build();

        // resource 已是 SAFE-12 摘要、其余字段无秘钥材质，全字段入 toString 无敏感顾虑。
        String text = event.toString();
        assertTrue(text, text.contains("基础设施"));
        assertTrue(text, text.contains("EXPORT"));
        assertTrue(text, text.contains("42"));
        assertTrue(text, text.contains("alice"));
        assertTrue(text, text.contains("INTERNAL"));
        assertTrue(text, text.contains("/api/infrastructure/connections/export"));
        assertTrue(text, text.contains("true"));
        assertTrue(text, text.contains("ERR_CODE"));
        assertTrue(text, text.contains("receipt=r1;count=5"));
    }
}
