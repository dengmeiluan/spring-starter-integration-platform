package io.github.dengmeiluan.infra.web;

import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogException;

import jakarta.servlet.http.HttpServletRequest;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

final class InfrastructureRequestFieldGuard {

    private InfrastructureRequestFieldGuard() {
    }

    static void requireOnly(HttpServletRequest request, String... allowedFields) {
        Set<String> allowed = Collections.unmodifiableSet(
                new LinkedHashSet<>(Arrays.asList(allowedFields)));
        for (String name : request.getParameterMap().keySet()) {
            if (!allowed.contains(name)) {
                throw new InfrastructureCatalogException(
                        InfrastructureCatalogErrorCode.INVALID_REQUEST);
            }
        }
    }
}
