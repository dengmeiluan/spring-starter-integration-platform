package io.github.dengmeiluan.infra.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Redis 值净化门禁（2026-11-29）。
 *
 * <p>用户裁决「REDIS 仅仅提供 key-value 查询即可」：查值必须可用，但回显到界面/回执的
 * 值不能把凭据原样带出。锁三件事：长值截断并标记、凭据形态打码、普通值不改写。
 */
class RedisValueMaskerTest {

    @Test
    void plainValuePassesThroughUnchanged() {
        RedisValueMasker.Masked m = RedisValueMasker.mask("{\"bondCode\":\"210001\",\"price\":101.5}");
        assertEquals("{\"bondCode\":\"210001\",\"price\":101.5}", m.getValue());
        assertFalse(m.isTruncated());
    }

    @Test
    void longValueIsTruncatedAndFlagged() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < RedisValueMasker.MAX_VALUE_LENGTH + 100; i++) {
            sb.append('x');
        }
        RedisValueMasker.Masked m = RedisValueMasker.mask(sb.toString());
        assertEquals(RedisValueMasker.MAX_VALUE_LENGTH, m.getValue().length());
        assertTrue(m.isTruncated(), "超长必须标记，界面要显式提示已截断");
    }

    @Test
    void jwtAndBearerAndKeyedSecretsAreMasked() {
        String jwt = "eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiJhZG1pbiJ9.abcdefghijklmn";
        assertFalse(RedisValueMasker.mask(jwt).getValue().contains("eyJhbGciOiJIUzI1NiJ9"),
                "JWT 不得原样外露");
        assertFalse(RedisValueMasker.mask("Authorization: Bearer abcdefgh12345678")
                        .getValue().contains("abcdefgh12345678"),
                "Bearer 令牌不得原样外露");
        assertFalse(RedisValueMasker.mask("{\"password\":\"S3cr3tP@ss\"}")
                        .getValue().contains("S3cr3tP@ss"),
                "键值形态口令不得原样外露");
        assertFalse(RedisValueMasker.mask("accessKey=AKIDabcdefghij")
                        .getValue().contains("AKIDabcdefghij"),
                "AK 不得原样外露");
    }

    @Test
    void nullStaysNull() {
        RedisValueMasker.Masked m = RedisValueMasker.mask(null);
        assertNull(m.getValue());
        assertFalse(m.isTruncated());
    }
}
