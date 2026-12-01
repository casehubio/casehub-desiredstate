package io.casehub.desiredstate.plugin.runtime.primitives;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.casehub.yaml.core.condition.ConditionEvaluator;
import io.casehub.yaml.plugin.api.MapServiceRegistry;
import io.casehub.yaml.plugin.api.Result;
import io.casehub.yaml.step.catalog.AptPluginSource;
import io.casehub.yaml.step.catalog.CompositePluginRegistry;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class CompareStatePluginTest {

    private static CompositePluginRegistry registry;
    private static MapServiceRegistry services;

    @BeforeAll
    static void setup() {
        registry = new CompositePluginRegistry();
        new AptPluginSource(new ObjectMapper()).populate(registry);
        services = new MapServiceRegistry();
        services.register(ConditionEvaluator.class,
                new ConditionEvaluator(CompareStatePluginTest::evaluateExpression));
    }

    @Test
    void mapsToPresent() {
        var result = execute(Map.of(
                "present-when", "true",
                "drifted-when", "false",
                "absent-when", "false"));

        assertThat(result).isInstanceOf(Result.Success.class);
        assertThat(result.output()).containsEntry("nodeStatus", "PRESENT");
    }

    @Test
    void mapsToDrifted() {
        var result = execute(Map.of(
                "present-when", "false",
                "drifted-when", "true",
                "absent-when", "false"));

        assertThat(result.output()).containsEntry("nodeStatus", "DRIFTED");
    }

    @Test
    void mapsToAbsent() {
        var result = execute(Map.of(
                "present-when", "false",
                "absent-when", "true"));

        assertThat(result.output()).containsEntry("nodeStatus", "ABSENT");
    }

    @Test
    void mapsToUnknownWhenNoConditionMatches() {
        var result = execute(Map.of(
                "present-when", "false"));

        assertThat(result).isInstanceOf(Result.Success.class);
        assertThat(result.output()).containsEntry("nodeStatus", "UNKNOWN");
    }

    @Test
    void absentCheckedBeforeDrifted() {
        var result = execute(Map.of(
                "present-when", "false",
                "drifted-when", "true",
                "absent-when", "true"));

        assertThat(result.output()).containsEntry("nodeStatus", "ABSENT");
    }

    @Test
    void handlesNullConditionValues() {
        var result = execute(Map.of(
                "present-when", "false"));

        assertThat(result).isInstanceOf(Result.Success.class);
        assertThat(result.output()).containsEntry("nodeStatus", "UNKNOWN");
    }

    private Result execute(Map<String, Object> params) {
        var definition = registry.resolve("compare-state")
                .orElseThrow(() -> new AssertionError("compare-state not registered"));
        return definition.action().execute(params, services);
    }

    private static boolean evaluateExpression(String expr, Map<String, Object> bindings) {
        return Boolean.parseBoolean(expr.trim());
    }
}
