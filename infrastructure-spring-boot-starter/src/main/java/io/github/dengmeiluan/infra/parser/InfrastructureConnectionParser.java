package io.github.dengmeiluan.infra.parser;

import io.github.dengmeiluan.infra.model.ResolvedInfrastructureConnection;
import io.github.dengmeiluan.infra.model.SourceLocator;

import java.util.Map;
import java.util.Set;

public interface InfrastructureConnectionParser {
    Set<String> productTypes();

    ResolvedInfrastructureConnection parse(SourceLocator source, Map<String, String> values);
}
