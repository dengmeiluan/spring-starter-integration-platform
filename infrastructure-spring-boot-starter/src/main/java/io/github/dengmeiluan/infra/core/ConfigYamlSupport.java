package io.github.dengmeiluan.infra.core;

import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;

import java.io.StringReader;

/** Shared YAML limits for configuration decoding and structured diffs. */
public final class ConfigYamlSupport {

    private ConfigYamlSupport() {
    }

    public static YAMLFactory newFactory() {
        return YAMLFactory.builder().loaderOptions(loaderOptions()).build();
    }

    public static void validate(String content) {
        // Jackson reads YAML events directly. Composer must also run so SnakeYAML's
        // collection-alias and nesting limits are enforced without constructing values.
        for (var ignored : new Yaml(loaderOptions()).composeAll(new StringReader(content))) {
            // Iteration validates every document, including documents after '---'.
        }
    }

    private static LoaderOptions loaderOptions() {
        LoaderOptions options = new LoaderOptions();
        options.setNestingDepthLimit(64);
        options.setMaxAliasesForCollections(50);
        return options;
    }
}
