package io.github.dengmeiluan.infra.dto;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import lombok.Data;

import java.util.Map;

@Data
public class InfrastructureConnectionWebSocketRequest {

    private String requestId;
    private String action;
    private Map<String, Object> payload;

    @JsonAnySetter
    public void rejectUnknownField(String name, Object value) {
        throw new IllegalArgumentException("INFRA_REQUEST_FIELD_UNSUPPORTED");
    }
}
