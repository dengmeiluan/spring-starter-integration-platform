package io.github.dengmeiluan.infra.vo;

import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogErrorCode;
import lombok.Value;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

@Value
public class InfrastructureResourceLiveSearchVO {
    String status;
    int candidateCount;
    List<InfrastructureResourceGroupVO> records;
    InfrastructureCatalogErrorCode errorCode;

    public InfrastructureResourceLiveSearchVO(
            String status,
            int candidateCount,
            List<InfrastructureResourceGroupVO> records,
            InfrastructureCatalogErrorCode errorCode) {
        this.status = status;
        this.candidateCount = candidateCount;
        this.records = Collections.unmodifiableList(new ArrayList<>(
                records == null ? Collections.emptyList() : records));
        this.errorCode = errorCode;
    }
}
