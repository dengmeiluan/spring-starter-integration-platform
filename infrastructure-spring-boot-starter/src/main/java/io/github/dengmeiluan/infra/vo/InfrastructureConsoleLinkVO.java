package io.github.dengmeiluan.infra.vo;

import lombok.Value;

@Value
public class InfrastructureConsoleLinkVO {
    String url;

    @Override
    public String toString() {
        return "InfrastructureConsoleLinkVO(urlPresent="
                + (url != null && !url.isEmpty()) + ")";
    }
}
