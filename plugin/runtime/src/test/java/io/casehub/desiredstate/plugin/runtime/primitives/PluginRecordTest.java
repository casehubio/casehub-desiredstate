package io.casehub.desiredstate.plugin.runtime.primitives;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.casehub.yaml.step.catalog.AptPluginSource;
import io.casehub.yaml.step.catalog.CompositePluginRegistry;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class PluginRecordTest {

    private static CompositePluginRegistry registry;

    @BeforeAll
    static void setupRegistry() {
        registry = new CompositePluginRegistry();
        new AptPluginSource(new ObjectMapper()).populate(registry);
    }

    @Test
    void compareStateRegistered() {
        assertThat(registry.resolve("compare-state"))
                .as("compare-state should be auto-registered via APT")
                .isNotNull();
    }

    @Test
    void jsonExtractRegistered() {
        assertThat(registry.resolve("json-extract"))
                .as("json-extract should be auto-registered via APT")
                .isNotNull();
    }

    @Test
    void graphqlCallRegistered() {
        assertThat(registry.resolve("graphql-call"))
                .as("graphql-call should be auto-registered via APT")
                .isNotNull();
    }

    @Test
    void approvalGateRegistered() {
        assertThat(registry.resolve("approval-gate"))
                .as("approval-gate should be auto-registered via APT")
                .isNotNull();
    }
}
