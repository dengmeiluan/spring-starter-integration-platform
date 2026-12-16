package io.github.dengmeiluan.infra.vo;

import lombok.Value;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

@Value
public class InfrastructureTableIndexVO {
    String name;
    boolean primary;
    boolean unique;
    List<String> columns;
    List<Integer> prefixLengths;

    public InfrastructureTableIndexVO(
            String name,
            boolean primary,
            boolean unique,
            List<String> columns,
            List<Integer> prefixLengths) {
        this.name = name;
        this.primary = primary;
        this.unique = unique;
        this.columns = immutableCopy(columns);
        this.prefixLengths = immutableCopy(prefixLengths);
    }

    private static <T> List<T> immutableCopy(List<T> values) {
        return Collections.unmodifiableList(new ArrayList<>(
                values == null ? Collections.emptyList() : values));
    }
}
