package io.github.dengmeiluan.infra.catalog;

import lombok.Value;

@Value
public class InfrastructureAccessScope {
    boolean viewAllowed;
    boolean configAllowed;
}
