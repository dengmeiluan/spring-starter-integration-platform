package io.github.dengmeiluan.infra.dto;

import com.fasterxml.jackson.annotation.JsonAnySetter;

/**
 * 2026-11-23 全栈审计：写请求 body 的未知字段必须 fail-closed。
 *
 * <p>Spring Boot 默认 {@code FAIL_ON_UNKNOWN_PROPERTIES=false}，拼错的字段会被静默
 * 忽略——模型/客户端以为改了一个值，实际没改。查询侧已有
 * {@code InfrastructureRequestFieldGuard}，这里给 JSON body 补同一道门。
 * {@code @JsonAnySetter} 命中未知键即抛错，Spring 转 400 INVALID_REQUEST。</p>
 */
public abstract class StrictJsonBody {

    @JsonAnySetter
    public void rejectUnknownField(String name, Object value) {
        throw new IllegalArgumentException("UNKNOWN_FIELD: " + name);
    }
}
