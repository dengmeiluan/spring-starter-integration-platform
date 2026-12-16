package io.github.dengmeiluan.infra.vo;

import io.github.dengmeiluan.infra.core.InfrastructureTemplateCompatibility;
import io.github.dengmeiluan.infra.core.InfrastructureTemplateKey;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

public final class InfrastructureConnectionTemplateVO {

    private final InfrastructureTemplateKey key;
    private final InfrastructureTemplateCompatibility compatibility;
    private final boolean requiresCredential;
    private final Map<String, byte[]> files;

    public InfrastructureConnectionTemplateVO(
            InfrastructureTemplateKey key,
            InfrastructureTemplateCompatibility compatibility,
            boolean requiresCredential,
            Map<String, byte[]> files) {
        this.key = key;
        this.compatibility = compatibility;
        this.requiresCredential = requiresCredential;
        this.files = copy(files);
    }

    public InfrastructureTemplateKey getKey() {
        return key;
    }

    public InfrastructureTemplateCompatibility getCompatibility() {
        return compatibility;
    }

    public boolean isRequiresCredential() {
        return requiresCredential;
    }

    public Map<String, byte[]> getFiles() {
        return copy(files);
    }

    private static Map<String, byte[]> copy(Map<String, byte[]> source) {
        Map<String, byte[]> target = new LinkedHashMap<>();
        for (Map.Entry<String, byte[]> entry : source.entrySet()) {
            target.put(entry.getKey(), entry.getValue().clone());
        }
        return Collections.unmodifiableMap(target);
    }
}
