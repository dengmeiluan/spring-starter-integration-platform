package io.github.dengmeiluan.infra.core;

import java.util.Objects;

/**
 * 健康结论。reasonCode 为 null 表示健康无需解释；
 * nextActionCode 为 "NONE" 表示无可执行的下一步（而非未知）。
 *
 * 本模块是被宿主应用依赖的 starter，抬高 JDK 地板是对每个使用方的破坏性变更，
 * 因此这里不用 record 而手写等价的不可变值对象：访问器刻意保持无 get 前缀，
 * 与 record 的契约逐字一致，将来 JDK 放开时可原地换成 record 而不动任何调用方。
 */
public final class InfrastructureHealthVerdict {

    private final InfrastructureConnectionHealthState state;
    private final String reasonCode;
    private final String nextActionCode;

    public InfrastructureHealthVerdict(InfrastructureConnectionHealthState state,
                                       String reasonCode,
                                       String nextActionCode) {
        this.state = state;
        this.reasonCode = reasonCode;
        this.nextActionCode = nextActionCode;
    }

    public InfrastructureConnectionHealthState state() {
        return state;
    }

    public String reasonCode() {
        return reasonCode;
    }

    public String nextActionCode() {
        return nextActionCode;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof InfrastructureHealthVerdict)) {
            return false;
        }
        InfrastructureHealthVerdict other = (InfrastructureHealthVerdict) o;
        return state == other.state
                && Objects.equals(reasonCode, other.reasonCode)
                && Objects.equals(nextActionCode, other.nextActionCode);
    }

    @Override
    public int hashCode() {
        return Objects.hash(state, reasonCode, nextActionCode);
    }

    @Override
    public String toString() {
        return "InfrastructureHealthVerdict[state=" + state
                + ", reasonCode=" + reasonCode
                + ", nextActionCode=" + nextActionCode + "]";
    }
}
