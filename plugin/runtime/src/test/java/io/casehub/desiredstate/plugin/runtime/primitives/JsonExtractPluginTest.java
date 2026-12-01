package io.casehub.desiredstate.plugin.runtime.primitives;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.casehub.yaml.plugin.api.MapServiceRegistry;
import io.casehub.yaml.plugin.api.Result;
import io.casehub.yaml.step.catalog.AptPluginSource;
import io.casehub.yaml.step.catalog.CompositePluginRegistry;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class JsonExtractPluginTest {

    private static CompositePluginRegistry registry;
    private static MapServiceRegistry services;

    @BeforeAll
    static void setup() {
        registry = new CompositePluginRegistry();
        var mapper = new ObjectMapper();
        new AptPluginSource(mapper).populate(registry);
        services = new MapServiceRegistry();
        services.register(ObjectMapper.class, mapper);
    }

    @Test
    void extractsSimpleFields() {
        var result = execute(Map.of(
                "input", "{\"name\": \"myapp\", \"port\": 8080}",
                "fields", Map.of("appName", "name", "appPort", "port")));

        assertThat(result).isInstanceOf(Result.Success.class);
        assertThat(result.output()).containsEntry("appName", "myapp");
        assertThat(result.output()).containsEntry("appPort", 8080);
    }

    @Test
    void extractsNestedFields() {
        var result = execute(Map.of(
                "input", "{\"data\": {\"user\": {\"email\": \"a@b.com\"}}}",
                "fields", Map.of("email", "data.user.email")));

        assertThat(result.output()).containsEntry("email", "a@b.com");
    }

    @Test
    void extractsArrayElements() {
        var result = execute(Map.of(
                "input", "{\"items\": [\"alpha\", \"beta\", \"gamma\"]}",
                "fields", Map.of("second", "items.1")));

        assertThat(result.output()).containsEntry("second", "beta");
    }

    @Test
    void missingPathOmittedFromOutput() {
        var result = execute(Map.of(
                "input", "{\"name\": \"myapp\"}",
                "fields", Map.of("missing", "nonexistent.path")));

        assertThat(result).isInstanceOf(Result.Success.class);
        assertThat(result.output()).doesNotContainKey("missing");
    }

    @Test
    void invalidJsonInputFails() {
        var result = execute(Map.of(
                "input", "not json {{{",
                "fields", Map.of("x", "y")));

        assertThat(result).isInstanceOf(Result.Failure.class);
    }

    @Test
    void extractsBooleans() {
        var result = execute(Map.of(
                "input", "{\"active\": true, \"archived\": false}",
                "fields", Map.of("isActive", "active", "isArchived", "archived")));

        assertThat(result).isInstanceOf(Result.Success.class);
        assertThat(result.output()).containsEntry("isActive", true);
        assertThat(result.output()).containsEntry("isArchived", false);
    }

    @Test
    void nullJsonValueResolvesToStringRepresentation() {
        var result = execute(Map.of(
                "input", "{\"value\": null}",
                "fields", Map.of("v", "value")));

        assertThat(result).isInstanceOf(Result.Success.class);
        assertThat(result.output()).containsEntry("v", "null");
    }

    @Test
    void acceptsMapInputDirectly() {
        var result = execute(Map.of(
                "input", Map.of("status", "ok", "count", 42),
                "fields", Map.of("s", "status", "c", "count")));

        assertThat(result.output()).containsEntry("s", "ok");
        assertThat(result.output()).containsEntry("c", 42);
    }

    @Test
    void extractsNumberTypes() {
        var result = execute(Map.of(
                "input", "{\"integer\": 42, \"decimal\": 3.14}",
                "fields", Map.of("i", "integer", "d", "decimal")));

        assertThat(result).isInstanceOf(Result.Success.class);
        assertThat(result.output()).containsEntry("i", 42);
        assertThat(result.output()).containsEntry("d", 3.14);
    }

    private Result execute(Map<String, Object> params) {
        var definition = registry.resolve("json-extract")
                .orElseThrow(() -> new AssertionError("json-extract not registered"));
        return definition.action().execute(params, services);
    }
}
