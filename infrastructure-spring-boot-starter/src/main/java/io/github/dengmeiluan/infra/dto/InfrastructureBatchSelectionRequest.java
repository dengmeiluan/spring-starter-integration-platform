package io.github.dengmeiluan.infra.dto;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import lombok.Data;

import javax.validation.Valid;
import javax.validation.constraints.NotBlank;
import javax.validation.constraints.NotNull;
import javax.validation.constraints.Size;
import java.util.ArrayList;
import java.util.List;

@Data
public class InfrastructureBatchSelectionRequest {

    public enum SelectionMode {
        EXPLICIT_IDS,
        FILTER_ALL
    }

    @NotNull
    private SelectionMode selectionMode;

    @Size(max = 1000)
    private List<String> connectionIds = new ArrayList<>();

    @Valid
    private InfrastructureConnectionQuery filter;

    @Size(max = 1000)
    private List<String> excludedIds = new ArrayList<>();

    @NotBlank
    private String snapshotVersion;

    @JsonAnySetter
    public void rejectUnknownField(String name, Object value) {
        throw new IllegalArgumentException("批量选择包含不支持的字段");
    }
}
