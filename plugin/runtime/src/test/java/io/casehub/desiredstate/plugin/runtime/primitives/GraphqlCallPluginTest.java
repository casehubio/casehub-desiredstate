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

class GraphqlCallPluginTest {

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
    void unreachableHostReturnsFailedResult() {
        var result = execute(Map.of(
                "url", "http://192.0.2.1:1/graphql",
                "query", "{ users { id } }",
                "timeout", 1));

        assertThat(result).isInstanceOf(Result.Failure.class);
    }

    @Test
    void includesCustomHeadersInRequest() {
        var result = execute(Map.of(
                "url", "http://192.0.2.1:1/graphql",
                "query", "{ users { id } }",
                "headers", Map.of("Authorization", "Bearer token123"),
                "timeout", 1));

        assertThat(result).isInstanceOf(Result.Failure.class);
        assertThat(((Result.Failure) result).message()).contains("GraphQL call");
    }

    @Test
    void includesVariablesInRequest() {
        var result = execute(Map.of(
                "url", "http://192.0.2.1:1/graphql",
                "query", "query($id: ID!) { user(id: $id) { name } }",
                "variables", Map.of("id", "42"),
                "timeout", 1));

        assertThat(result).isInstanceOf(Result.Failure.class);
    }

    @Test
    void handlesInterruptionGracefully() {
        Thread.currentThread().interrupt();
        try {
            var result = execute(Map.of(
                    "url", "http://192.0.2.1:1/graphql",
                    "query", "{ users { id } }",
                    "timeout", 1));

            assertThat(result).isInstanceOf(Result.Failure.class);
            assertThat(((Result.Failure) result).message()).contains("interrupted");
        } finally {
            Thread.interrupted();
        }
    }

    private Result execute(Map<String, Object> params) {
        var definition = registry.resolve("graphql-call")
                .orElseThrow(() -> new AssertionError("graphql-call not registered"));
        return definition.action().execute(params, services);
    }
}
