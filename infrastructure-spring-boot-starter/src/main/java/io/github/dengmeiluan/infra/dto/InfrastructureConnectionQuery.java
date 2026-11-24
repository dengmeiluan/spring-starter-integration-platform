package io.github.dengmeiluan.infra.dto;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import lombok.Data;

import java.util.ArrayList;
import java.util.List;

@Data
public class InfrastructureConnectionQuery {
    private List<String> regions = new ArrayList<>();
    private List<String> instances = new ArrayList<>();
    private List<String> namespaces = new ArrayList<>();
    private List<String> groups = new ArrayList<>();
    private List<String> categories = new ArrayList<>();
    private List<String> productTypes = new ArrayList<>();
    private List<String> environments = new ArrayList<>();
    private List<String> providerTypes = new ArrayList<>();
    private List<String> architectureTypes = new ArrayList<>();
    private List<String> accessModes = new ArrayList<>();
    private List<String> parseStatuses = new ArrayList<>();
    private List<String> connectivityStatuses = new ArrayList<>();
    /** 服务端分页新契约（2.0.0）：凭据状态筛选下推投影列 credential_status。 */
    private List<String> credentialStatuses = new ArrayList<>();
    /**
     * 健康结论筛选（HEALTHY/DEGRADED/BLOCKED/UNKNOWN）。
     * 「只看异常」= healthStates=[DEGRADED,BLOCKED]，下推 V8 部分索引，
     * 不再全量拉回前端过滤。
     */
    private List<String> healthStates = new ArrayList<>();
    private List<String> exportFormats = new ArrayList<>();
    private String keyword;
    /**
     * 2026-11-23 全栈审计：分页翻页时选项值域通常未变，无需每页重复下发。
     * true（默认）= 首次加载/筛选变更；false = 仅翻页，服务端 options 回 null，前端沿用旧值。
     */
    private boolean includeOptions = true;

    /** 服务端分页新契约（2.0.0）：默认第 1 页 / 每页 20 条（Normalizer 收敛上限 1000，2.0.18 随控制台分页档位放宽）。 */
    private int pageNum = 1;
    private int pageSize = 20;
    /** 排序键白名单：name/verifiedAt/latency（未知键回退 name）。 */
    private String sortBy = "name";
    /** asc/desc（Normalizer 归一小写，非 desc 收敛 asc）。 */
    private String sortOrder = "asc";

    @JsonAnySetter
    public void rejectUnknownField(String name, Object value) {
        throw new IllegalArgumentException("连接筛选包含不支持的字段");
    }
}
