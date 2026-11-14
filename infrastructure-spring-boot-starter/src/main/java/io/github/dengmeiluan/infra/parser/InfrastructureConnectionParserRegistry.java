package io.github.dengmeiluan.infra.parser;

import io.github.dengmeiluan.infra.common.BizException;
import io.github.dengmeiluan.infra.model.ResolvedInfrastructureConnection;
import io.github.dengmeiluan.infra.model.SourceLocator;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class InfrastructureConnectionParserRegistry {

    private final Map<String, InfrastructureConnectionParser> parsers;

    public InfrastructureConnectionParserRegistry(List<InfrastructureConnectionParser> parserList) {
        Map<String, InfrastructureConnectionParser> registrations = new LinkedHashMap<>();
        for (InfrastructureConnectionParser parser : parserList) {
            for (String productType : parser.productTypes()) {
                InfrastructureConnectionParser previous = registrations.putIfAbsent(productType, parser);
                if (previous != null) {
                    throw new IllegalArgumentException("基础设施解析器产品类型重复: " + productType);
                }
            }
        }
        this.parsers = Collections.unmodifiableMap(registrations);
    }

    public ResolvedInfrastructureConnection parse(SourceLocator source, Map<String, String> values) {
        InfrastructureConnectionParser parser = parsers.get(source.getProductType());
        if (parser == null) {
            throw new BizException("该基础设施类型尚未适配");
        }
        if (allObservedValuesBlank(values)) {
            throw new InfrastructureConnectionParseException(
                    "Environment configuration is empty",
                    "ENVIRONMENT_NOT_CONFIGURED",
                    parserType(parser), values.keySet());
        }
        try {
            return parser.parse(source, values);
        } catch (InfrastructureConnectionParseException exception) {
            throw new InfrastructureConnectionParseException(
                    exception.getMessage(), exception.getReasonCode(),
                    parserType(parser), values.keySet());
        } catch (BizException exception) {
            throw new InfrastructureConnectionParseException(
                    exception.getMessage(), "CONFIG_VALUE_INVALID",
                    parserType(parser), values.keySet());
        }
    }

    private boolean allObservedValuesBlank(Map<String, String> values) {
        return values != null
                && !values.isEmpty()
                && values.values().stream().allMatch(
                        value -> value == null || value.trim().isEmpty());
    }

    private String parserType(InfrastructureConnectionParser parser) {
        String simpleName = parser.getClass().getSimpleName();
        if (!simpleName.isEmpty()) {
            return simpleName;
        }
        String className = parser.getClass().getName();
        int packageSeparator = className.lastIndexOf('.');
        return packageSeparator < 0 ? className : className.substring(packageSeparator + 1);
    }
}
