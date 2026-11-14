package io.github.dengmeiluan.infra.core;

import java.util.Objects;

/**
 * 健康结论的呈现层三元组：一句人话 + 一个动作码 + 一个按钮文案。
 *
 * 本模块是被宿主应用依赖的 starter，不抬高 JDK 地板，因此这里不用 record 而手写
 * 等价的不可变值对象：访问器刻意保持无 get 前缀，与 record 的契约逐字一致，
 * 与同包的 {@link InfrastructureHealthVerdict} 写法保持一致。
 */
public final class InfrastructureHealthNarration {

    private final String reasonText;
    private final String nextActionCode;
    private final String nextActionLabel;

    public InfrastructureHealthNarration(String reasonText,
                                         String nextActionCode,
                                         String nextActionLabel) {
        this.reasonText = reasonText;
        this.nextActionCode = nextActionCode;
        this.nextActionLabel = nextActionLabel;
    }

    public String reasonText() {
        return reasonText;
    }

    public String nextActionCode() {
        return nextActionCode;
    }

    public String nextActionLabel() {
        return nextActionLabel;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof InfrastructureHealthNarration)) {
            return false;
        }
        InfrastructureHealthNarration other = (InfrastructureHealthNarration) o;
        return Objects.equals(reasonText, other.reasonText)
                && Objects.equals(nextActionCode, other.nextActionCode)
                && Objects.equals(nextActionLabel, other.nextActionLabel);
    }

    @Override
    public int hashCode() {
        return Objects.hash(reasonText, nextActionCode, nextActionLabel);
    }

    @Override
    public String toString() {
        return "InfrastructureHealthNarration[reasonText=" + reasonText
                + ", nextActionCode=" + nextActionCode
                + ", nextActionLabel=" + nextActionLabel + "]";
    }
}
