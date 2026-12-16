package io.github.dengmeiluan.infra.common;

import jakarta.servlet.http.HttpServletRequest;

public final class InfrastructureRequestPath {

    private static final String ROOT = "/api/infrastructure";

    private InfrastructureRequestPath() {
    }

    public static boolean matches(HttpServletRequest request) {
        if (request == null) {
            return false;
        }
        String uri = request.getRequestURI();
        String contextPath = request.getContextPath();
        if (uri == null) {
            return false;
        }
        if (contextPath != null && !contextPath.isEmpty()) {
            if (!uri.startsWith(contextPath)) {
                return false;
            }
            uri = uri.substring(contextPath.length());
        }
        return ROOT.equals(uri) || uri.startsWith(ROOT + "/");
    }
}
