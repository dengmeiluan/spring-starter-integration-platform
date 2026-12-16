package io.github.dengmeiluan.infra.registry;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * Immutable capability facts for one infrastructure product. Instances live only
 * inside {@link InfrastructureProductCapabilityRegistry}, the single fact source
 * replacing the previously drifting hardcoded product sets.
 */
public final class InfrastructureProductDescriptor {

    private final String productKey;
    private final String architectureType;
    private final boolean database;
    private final boolean parserSupported;
    private final boolean connectivityVerifiable;
    private final String permissionProofKind;
    private final List<String> revealFields;
    private final List<String> copyFormats;

    InfrastructureProductDescriptor(String productKey,
                                    String architectureType,
                                    boolean database,
                                    boolean parserSupported,
                                    boolean connectivityVerifiable,
                                    String permissionProofKind,
                                    List<String> revealFields,
                                    List<String> copyFormats) {
        this.productKey = Objects.requireNonNull(productKey, "Product key is required");
        this.architectureType = Objects.requireNonNull(architectureType,
                "Architecture type is required");
        this.database = database;
        this.parserSupported = parserSupported;
        this.connectivityVerifiable = connectivityVerifiable;
        this.permissionProofKind = Objects.requireNonNull(permissionProofKind,
                "Permission proof kind is required");
        this.revealFields = Collections.unmodifiableList(
                new ArrayList<>(Objects.requireNonNull(revealFields, "Reveal fields are required")));
        this.copyFormats = Collections.unmodifiableList(
                new ArrayList<>(Objects.requireNonNull(copyFormats, "Copy formats are required")));
    }

    public String getProductKey() {
        return productKey;
    }

    public String getArchitectureType() {
        return architectureType;
    }

    public boolean isDatabase() {
        return database;
    }

    public boolean isParserSupported() {
        return parserSupported;
    }

    public boolean isConnectivityVerifiable() {
        return connectivityVerifiable;
    }

    public String getPermissionProofKind() {
        return permissionProofKind;
    }

    public List<String> getRevealFields() {
        return revealFields;
    }

    public List<String> getCopyFormats() {
        return copyFormats;
    }

    @Override
    public String toString() {
        return "InfrastructureProductDescriptor{productKey='" + productKey
                + "', architectureType='" + architectureType + "'}";
    }
}
