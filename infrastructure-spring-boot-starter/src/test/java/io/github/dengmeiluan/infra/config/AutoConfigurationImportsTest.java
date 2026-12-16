package io.github.dengmeiluan.infra.config;

import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.context.annotation.ImportCandidates;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertTrue;

class AutoConfigurationImportsTest {

    @Test
    void starterAutoConfigurationsAreRegistered() {
        List<String> candidates = ImportCandidates
                .load(AutoConfiguration.class, getClass().getClassLoader())
                .getCandidates();

        assertTrue(candidates.contains(InfrastructureAutoConfiguration.class.getName()));
        assertTrue(candidates.contains(InfrastructureMcpAutoConfiguration.class.getName()));
        assertTrue(candidates.contains(InfrastructureConsoleModeAutoConfiguration.class.getName()));
    }
}
