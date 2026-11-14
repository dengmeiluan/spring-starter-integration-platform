package io.github.dengmeiluan.infra.entity;

import lombok.Data;
import lombok.ToString;

import java.time.LocalDateTime;

@Data
public class InfrastructurePlatformLink {

    private Long id;
    private String platformGroup;
    private String linkName;
    private String environment;
    private String url;
    private String account;
    @ToString.Exclude
    private String secretCipher;
    private String remark;
    private Integer sortNo;
    private String createdBy;
    private String updatedBy;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
    /**
     * 软删标记。PG 方言（V1 基线）里本列是 BOOLEAN——必须是 Boolean 而非 Integer：
     * Integer 会让 mapper 写入整数字面量/读回 boolean 失败（PolarDB 实测双向皆炸：
     * insert 报 column "deleted" is of type boolean but expression is of type integer，
     * 读回报 不良的类型值 int : f）。
     */
    private Boolean deleted;
}
