package io.github.dengmeiluan.infra.dto;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import lombok.Data;

import java.util.ArrayList;
import java.util.List;

/**
 * 连接中心「实例视图」查询（2026-11-25）。
 *
 * <p>语义与 {@link InfrastructureConnectionQuery} 刻意分开：连接视图的一行是
 * 「来源里的一个配置条目」，实例视图的一行是「去重后的物理实例」——两者的筛选
 * 值域相同（产品/环境），但分页口径与排序不同。混用一个 DTO 会让「按 name 排序」
 * 这类连接侧白名单参数悄悄出现在实例侧并被静默忽略。</p>
 */
@Data
public class InfrastructureConnectionInstanceQuery {
    private List<String> productTypes = new ArrayList<>();
    private List<String> environments = new ArrayList<>();
    private String keyword;
    private int pageNum = 1;
    private int pageSize = 20;

    @JsonAnySetter
    public void rejectUnknownField(String name, Object value) {
        throw new IllegalArgumentException("实例视图筛选包含不支持的字段");
    }
}
