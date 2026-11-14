package io.github.dengmeiluan.infra.parser;

import io.github.dengmeiluan.infra.common.BizException;

import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.Locale;
import java.util.StringJoiner;
import java.util.regex.Pattern;

final class HostPortListParser {

    private static final int MAX_ENDPOINT_LENGTH = 8_192;
    private static final int MAX_NODES = 128;

    private HostPortListParser() {
    }

    static String normalize(String value, char delimiter, String errorMessage) {
        return normalize(value, delimiter, errorMessage, false);
    }

    /**
     * allowUrl=true 时接受 http(s):// URL endpoint（RocketMQ MSE nameserver 形态）；
     * Kafka bootstrap.servers 等纯 host:port 协议保持拒绝 scheme 的旧语义。
     */
    static String normalize(String value, char delimiter, String errorMessage, boolean allowUrl) {
        if (value == null || value.trim().isEmpty() || value.length() > MAX_ENDPOINT_LENGTH) {
            throw invalid(errorMessage);
        }
        for (int index = 0; index < value.length(); index++) {
            if (Character.isISOControl(value.charAt(index))) {
                throw invalid(errorMessage);
            }
        }
        String[] nodes = value.split(Pattern.quote(String.valueOf(delimiter)), -1);
        if (nodes.length == 0 || nodes.length > MAX_NODES) {
            throw invalid(errorMessage);
        }
        StringJoiner normalized = new StringJoiner(String.valueOf(delimiter));
        for (String node : nodes) {
            normalized.add(normalizeNode(node.trim(), errorMessage, allowUrl));
        }
        return normalized.toString();
    }

    static String normalizeSingle(String value, int defaultPort, String errorMessage) {
        if (defaultPort < 1 || defaultPort > 65_535
                || value == null || value.trim().isEmpty()
                || value.indexOf(',') >= 0 || value.indexOf(';') >= 0) {
            throw invalid(errorMessage);
        }
        for (int index = 0; index < value.length(); index++) {
            if (Character.isISOControl(value.charAt(index))) {
                throw invalid(errorMessage);
            }
        }
        String candidate = value.trim();
        if (candidate.startsWith("[")) {
            int bracketEnd = candidate.indexOf(']');
            if (bracketEnd <= 1) {
                throw invalid(errorMessage);
            }
            if (bracketEnd == candidate.length() - 1) {
                candidate = candidate + ":" + defaultPort;
            } else if (candidate.charAt(bracketEnd + 1) != ':') {
                throw invalid(errorMessage);
            }
        } else if (candidate.indexOf(':') < 0) {
            candidate = candidate + ":" + defaultPort;
        }
        return normalize(candidate, ',', errorMessage);
    }

    private static String normalizeNode(String node, String errorMessage) {
        return normalizeNode(node, errorMessage, false);
    }

    private static String normalizeNode(String node, String errorMessage, boolean allowUrl) {
        // 二百九十七批：URL endpoint（http://host[:port][/path]）——阿里云 MSE 等
        // 托管 RocketMQ 的 nameserver 即此形态，此前 indexOf('/') 一刀切直接判非法，
        // 造成整条连接「来源未解析」。scheme 原样保留（RocketMQ 客户端 endpoint
        // 接受），剥离后对 host[:port] 复用既有校验。allowUrl 按产品开关：
        // RocketMQ nameserver 接受；Kafka bootstrap.servers 等纯 host:port 协议仍拒。
        String lowered = node.toLowerCase(Locale.ROOT);
        if (allowUrl && (lowered.startsWith("http://") || lowered.startsWith("https://"))) {
            int schemeEnd = lowered.indexOf("://") + 3;
            String rest = node.substring(schemeEnd);
            int pathStart = rest.indexOf('/');
            String authority = pathStart >= 0 ? rest.substring(0, pathStart) : rest;
            if (authority.isEmpty()
                    || authority.indexOf('@') >= 0
                    || authority.indexOf('?') >= 0
                    || authority.indexOf('#') >= 0) {
                throw invalid(errorMessage);
            }
            normalizeNode(authority, errorMessage);
            return node;
        }
        if (node.isEmpty()
                || node.indexOf('/') >= 0
                || node.indexOf('?') >= 0
                || node.indexOf('#') >= 0
                || node.indexOf('@') >= 0) {
            throw invalid(errorMessage);
        }
        String host;
        String portText;
        boolean ipv6 = node.charAt(0) == '[';
        if (ipv6) {
            int bracketEnd = node.indexOf(']');
            if (bracketEnd <= 1
                    || bracketEnd + 2 > node.length()
                    || node.charAt(bracketEnd + 1) != ':'
                    || node.indexOf('[', 1) >= 0
                    || node.indexOf(']', bracketEnd + 1) >= 0) {
                throw invalid(errorMessage);
            }
            host = node.substring(1, bracketEnd);
            portText = node.substring(bracketEnd + 2);
            validateIpv6(host, errorMessage);
        } else {
            int separator = node.indexOf(':');
            if (separator <= 0 || separator != node.lastIndexOf(':')) {
                throw invalid(errorMessage);
            }
            host = node.substring(0, separator);
            portText = node.substring(separator + 1);
            validateHostnameOrIpv4(host, errorMessage);
        }
        int port = parsePort(portText, errorMessage);
        String normalizedHost = host.toLowerCase(Locale.ROOT);
        return (ipv6 ? "[" + normalizedHost + "]" : normalizedHost) + ":" + port;
    }

    private static void validateIpv6(String host, String errorMessage) {
        if (host.indexOf('%') >= 0) {
            throw invalid(errorMessage);
        }
        try {
            InetAddress address = InetAddress.getByName(host);
            if (!(address instanceof Inet6Address)) {
                throw invalid(errorMessage);
            }
        } catch (UnknownHostException exception) {
            throw invalid(errorMessage);
        }
    }

    private static void validateHostnameOrIpv4(String host, String errorMessage) {
        if (host.matches("[0-9.]+")) {
            String[] octets = host.split("\\.", -1);
            if (octets.length != 4) {
                throw invalid(errorMessage);
            }
            for (String octet : octets) {
                if (!octet.matches("[0-9]{1,3}") || Integer.parseInt(octet) > 255) {
                    throw invalid(errorMessage);
                }
            }
            return;
        }
        if (host.length() > 253) {
            throw invalid(errorMessage);
        }
        String[] labels = host.split("\\.", -1);
        for (String label : labels) {
            if (label.length() > 63
                    || !label.matches("[A-Za-z0-9](?:[A-Za-z0-9-]*[A-Za-z0-9])?")) {
                throw invalid(errorMessage);
            }
        }
    }

    private static int parsePort(String portText, String errorMessage) {
        if (!portText.matches("[0-9]{1,5}")) {
            throw invalid(errorMessage);
        }
        int port = Integer.parseInt(portText);
        if (port < 1 || port > 65_535) {
            throw invalid(errorMessage);
        }
        return port;
    }

    private static BizException invalid(String errorMessage) {
        return new BizException(errorMessage);
    }
}
