package io.github.dengmeiluan.infra.vo;

import lombok.Value;

@Value
public class InfrastructureTableColumnVO {
    String name;
    String type;
    Long length;
    Integer precision;
    Integer scale;
    boolean nullable;
    String defaultValue;
    Integer primaryKeyPosition;
    boolean generated;
    boolean autoIncrement;
    String comment;
}
