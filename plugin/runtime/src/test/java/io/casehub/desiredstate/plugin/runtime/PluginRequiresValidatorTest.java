package io.casehub.desiredstate.plugin.runtime;

import io.casehub.desiredstate.plugin.model.PluginHeader;
import io.casehub.desiredstate.plugin.model.PluginModel;
import io.casehub.desiredstate.plugin.model.PluginRequires;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class PluginRequiresValidatorTest {

    @Test
    void validPluginPassesSilently() {
        var plugin = pluginWith("monitoring", "1.0.0",
            new PluginRequires(Optional.of("[1.0,2.0)"), List.of("rest-call"), List.of()));
        var violations = PluginRequiresValidator.validate(
            List.of(plugin), "1.5.0",
            Set.of("rest-call", "compare-state"), Set.of("monitoring"));
        assertThat(violations).isEmpty();
    }

    @Test
    void runtimeVersionOutOfRange() {
        var plugin = pluginWith("monitoring", "1.0.0",
            new PluginRequires(Optional.of("[1.2,2.0)"), List.of(), List.of()));
        var violations = PluginRequiresValidator.validate(
            List.of(plugin), "1.1.0",
            Set.of(), Set.of());
        assertThat(violations).hasSize(1);
        assertThat(violations.get(0).message()).contains("1.1.0").contains("[1.2,2.0)");
    }

    @Test
    void missingRequiredPrimitive() {
        var plugin = pluginWith("monitoring", "1.0.0",
            new PluginRequires(Optional.empty(), List.of("graphql-call"), List.of()));
        var violations = PluginRequiresValidator.validate(
            List.of(plugin), "1.0.0",
            Set.of("rest-call"), Set.of());
        assertThat(violations).hasSize(1);
        assertThat(violations.get(0).message()).contains("graphql-call");
    }

    @Test
    void missingRequiredType() {
        var plugin = pluginWith("alert-channel", "2.1.0",
            new PluginRequires(Optional.empty(), List.of(), List.of("monitoring-endpoint")));
        var violations = PluginRequiresValidator.validate(
            List.of(plugin), "1.0.0",
            Set.of(), Set.of());
        assertThat(violations).hasSize(1);
        assertThat(violations.get(0).message()).contains("monitoring-endpoint");
    }

    @Test
    void multiplePluginsMultipleErrors() {
        var p1 = pluginWith("plugin-a", "1.0.0",
            new PluginRequires(Optional.of("[2.0,)"), List.of("missing-prim"), List.of()));
        var p2 = pluginWith("plugin-b", "1.0.0",
            new PluginRequires(Optional.empty(), List.of(), List.of("missing-type")));
        var violations = PluginRequiresValidator.validate(
            List.of(p1, p2), "1.0.0", Set.of(), Set.of());
        assertThat(violations).hasSize(3);
    }

    @Test
    void emptyRequiresPassesSilently() {
        var plugin = pluginWith("monitoring", "1.0.0", PluginRequires.NONE);
        var violations = PluginRequiresValidator.validate(
            List.of(plugin), "1.0.0", Set.of(), Set.of());
        assertThat(violations).isEmpty();
    }

    @Test
    void nullRequiresPassesSilently() {
        var plugin = pluginWith("monitoring", "1.0.0", null);
        var violations = PluginRequiresValidator.validate(
            List.of(plugin), "1.0.0", Set.of(), Set.of());
        assertThat(violations).isEmpty();
    }

    @Test
    void formatViolationsGroupsByPlugin() {
        var violations = List.of(
            new PluginRequiresValidator.RequiresViolation("plugin-a", "1.0.0", "error 1"),
            new PluginRequiresValidator.RequiresViolation("plugin-a", "1.0.0", "error 2"),
            new PluginRequiresValidator.RequiresViolation("plugin-b", "2.0.0", "error 3"));
        String formatted = PluginRequiresValidator.formatViolations(violations);
        assertThat(formatted).startsWith("Plugin validation failed:");
        assertThat(formatted).contains("plugin-a v1.0.0:");
        assertThat(formatted).contains("plugin-b v2.0.0:");
        assertThat(formatted).contains("- error 1");
        assertThat(formatted).contains("- error 2");
        assertThat(formatted).contains("- error 3");
    }

    @Test
    void unknownRuntimeVersionSkipsRangeCheck() {
        var plugin = pluginWith("monitoring", "1.0.0",
            new PluginRequires(Optional.of("[2.0,)"), List.of(), List.of()));
        var violations = PluginRequiresValidator.validate(
            List.of(plugin), "unknown", Set.of(), Set.of());
        assertThat(violations).isEmpty();
    }

    private PluginModel pluginWith(String type, String version, PluginRequires requires) {
        var header = new PluginHeader(type, version, null, Map.of(), null, requires);
        return new PluginModel(header, null, List.of(), null, List.of(), null, null);
    }
}
