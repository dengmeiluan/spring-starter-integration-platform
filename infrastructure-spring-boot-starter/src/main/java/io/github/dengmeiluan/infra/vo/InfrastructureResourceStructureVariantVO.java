package io.github.dengmeiluan.infra.vo;

import lombok.Value;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

@Value
public class InfrastructureResourceStructureVariantVO {
    String structureVariantId;
    int physicalResourceCount;
    List<String> environments;

    public InfrastructureResourceStructureVariantVO(
            String structureVariantId,
            int physicalResourceCount,
            List<String> environments) {
        this.structureVariantId = structureVariantId;
        this.physicalResourceCount = physicalResourceCount;
        this.environments = Collections.unmodifiableList(new ArrayList<>(
                environments == null ? Collections.emptyList() : environments));
    }
}
