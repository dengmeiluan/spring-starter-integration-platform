package io.github.dengmeiluan.infra.catalog;

import io.github.dengmeiluan.infra.scanner.InfrastructureResourceScanner;
import org.springframework.stereotype.Component;

import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Component
public class InfrastructureResourceScannerRegistry {
    private final Map<InfrastructureProductType, InfrastructureResourceScanner> scanners;

    public InfrastructureResourceScannerRegistry(List<InfrastructureResourceScanner> scanners) {
        Map<InfrastructureProductType, InfrastructureResourceScanner> registrations =
                new EnumMap<>(InfrastructureProductType.class);
        if (scanners != null) {
            for (InfrastructureResourceScanner scanner : scanners) {
                register(registrations, scanner);
            }
        }
        this.scanners = Collections.unmodifiableMap(registrations);
        System.err.println("[SCANNER-REGISTRY] registered=" + registrations.keySet());
    }

    public InfrastructureResourceScanner require(InfrastructureProductType productType) {
        if (productType == null) {
            throw new InfrastructureCatalogException(
                    InfrastructureCatalogErrorCode.INVALID_REQUEST);
        }
        InfrastructureResourceScanner scanner = scanners.get(productType);
        if (scanner == null) {
            throw new InfrastructureCatalogException(
                    InfrastructureCatalogErrorCode.SOURCE_DISABLED);
        }
        return scanner;
    }

    private static void register(
            Map<InfrastructureProductType, InfrastructureResourceScanner> registrations,
            InfrastructureResourceScanner scanner) {
        if (scanner == null) {
            throw new IllegalArgumentException("Invalid infrastructure resource scanner");
        }
        Set<InfrastructureProductType> productTypes = scanner.productTypes();
        if (productTypes == null || productTypes.isEmpty() || productTypes.contains(null)) {
            throw new IllegalArgumentException("Invalid infrastructure scanner product set");
        }
        for (InfrastructureProductType productType : productTypes) {
            InfrastructureResourceScanner previous =
                    registrations.putIfAbsent(productType, scanner);
            if (previous != null) {
                throw new IllegalArgumentException("Duplicate infrastructure resource scanner");
            }
        }
    }
}
