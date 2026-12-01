package io.casehub.desiredstate.plugin.runtime;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.casehub.yaml.step.catalog.AptPluginSource;
import io.casehub.yaml.step.catalog.CompositePluginRegistry;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class PlatformPrimitiveRegistrationTest {

    @Test
    void platformPrimitivesAutoRegisterFromClasspath() {
        var registry = new CompositePluginRegistry();
        new AptPluginSource(new ObjectMapper()).populate(registry);

        assertThat(registry.resolve("rest-call")).isPresent();
        assertThat(registry.resolve("assert")).isPresent();
        assertThat(registry.resolve("process")).isPresent();
    }

    @Test
    void desiredStatePrimitivesAutoRegisterViaApt() {
        var registry = new CompositePluginRegistry();
        new AptPluginSource(new ObjectMapper()).populate(registry);

        assertThat(registry.resolve("compare-state")).isPresent();
        assertThat(registry.resolve("json-extract")).isPresent();
        assertThat(registry.resolve("graphql-call")).isPresent();
        assertThat(registry.resolve("approval-gate")).isPresent();
    }

    @Test
    void allPrimitivesResolveFromAptOnly() {
        var registry = new CompositePluginRegistry();
        new AptPluginSource(new ObjectMapper()).populate(registry);

        for (String name : java.util.List.of("rest-call", "graphql-call", "json-extract",
                "compare-state", "assert", "approval-gate")) {
            assertThat(registry.resolve(name))
                    .as("primitive '%s' should resolve via APT", name)
                    .isPresent();
        }
    }
}
