package io.github.dengmeiluan.infra.vo;

import lombok.Value;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

@Value
public class InfrastructureResourceDetailVO {
    InfrastructureResourceGroupVO resource;
    List<InfrastructureResourceStructureVariantVO> structureVariants;
    List<InfrastructureResourceLocationVO> locations;
    List<InfrastructureResourceScanStateVO> scanStates;
    InfrastructureResourceActionCapabilitiesVO capabilities;
    List<InfrastructureResourceLocationHealthVO> locationHealth;

    public InfrastructureResourceDetailVO(
            InfrastructureResourceGroupVO resource,
            List<InfrastructureResourceLocationVO> locations,
            List<InfrastructureResourceScanStateVO> scanStates) {
        this(resource, Collections.emptyList(), locations, scanStates);
    }

    public InfrastructureResourceDetailVO(
            InfrastructureResourceGroupVO resource,
            List<InfrastructureResourceStructureVariantVO> structureVariants,
            List<InfrastructureResourceLocationVO> locations,
            List<InfrastructureResourceScanStateVO> scanStates) {
        this(resource, structureVariants, locations, scanStates, null);
    }

    public InfrastructureResourceDetailVO(
            InfrastructureResourceGroupVO resource,
            List<InfrastructureResourceStructureVariantVO> structureVariants,
            List<InfrastructureResourceLocationVO> locations,
            List<InfrastructureResourceScanStateVO> scanStates,
            InfrastructureResourceActionCapabilitiesVO capabilities) {
        this(resource, structureVariants, locations, scanStates, capabilities,
                Collections.emptyList());
    }

    public InfrastructureResourceDetailVO(
            InfrastructureResourceGroupVO resource,
            List<InfrastructureResourceStructureVariantVO> structureVariants,
            List<InfrastructureResourceLocationVO> locations,
            List<InfrastructureResourceScanStateVO> scanStates,
            InfrastructureResourceActionCapabilitiesVO capabilities,
            List<InfrastructureResourceLocationHealthVO> locationHealth) {
        this.resource = resource;
        this.structureVariants = immutableCopy(structureVariants);
        this.locations = immutableCopy(locations);
        this.scanStates = immutableCopy(scanStates);
        this.capabilities = capabilities;
        this.locationHealth = immutableCopy(locationHealth);
    }

    private static <T> List<T> immutableCopy(List<T> values) {
        return Collections.unmodifiableList(new ArrayList<>(
                values == null ? Collections.emptyList() : values));
    }
}
