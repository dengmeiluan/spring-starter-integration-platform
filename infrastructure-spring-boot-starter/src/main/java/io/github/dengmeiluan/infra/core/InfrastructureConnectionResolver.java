package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.dto.InfrastructureConnectionQuery;
import io.github.dengmeiluan.infra.model.ResolvedInfrastructureConnection;
import io.github.dengmeiluan.infra.model.SourceLocator;

import java.util.List;
import java.util.function.Consumer;
import java.util.function.Function;

public interface InfrastructureConnectionResolver {
    List<SourceLocator> discoverSources(InfrastructureConnectionQuery query);

    default List<SourceLocator> discoverSources(
            InfrastructureConnectionQuery query, Consumer<String> warningConsumer) {
        return discoverSources(query);
    }

    <T> T withResolvedConnection(
            SourceLocator source,
            Function<ResolvedInfrastructureConnection, T> callback);
}
