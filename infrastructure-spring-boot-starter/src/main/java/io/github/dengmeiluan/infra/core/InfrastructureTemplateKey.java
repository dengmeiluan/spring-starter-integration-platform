package io.github.dengmeiluan.infra.core;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Value;

import java.util.Objects;

@Value
public class InfrastructureTemplateKey {
    String productType;
    String stack;
    String stackVersion;
    String outputFormat;
    String credentialMode;

    @JsonCreator
    public InfrastructureTemplateKey(
                                     @JsonProperty("productType") String productType,
                                     @JsonProperty("stack") String stack,
                                     @JsonProperty("stackVersion") String stackVersion,
                                     @JsonProperty("outputFormat") String outputFormat,
                                     @JsonProperty("credentialMode") String credentialMode) {
        this.productType = Objects.requireNonNull(productType, "productType");
        this.stack = Objects.requireNonNull(stack, "stack");
        this.stackVersion = Objects.requireNonNull(stackVersion, "stackVersion");
        this.outputFormat = Objects.requireNonNull(outputFormat, "outputFormat");
        this.credentialMode = Objects.requireNonNull(credentialMode, "credentialMode");
    }

    @JsonAnySetter
    public void rejectUnknownField(String name, Object value) {
        throw new IllegalArgumentException("模板键包含不支持的字段");
    }
}
