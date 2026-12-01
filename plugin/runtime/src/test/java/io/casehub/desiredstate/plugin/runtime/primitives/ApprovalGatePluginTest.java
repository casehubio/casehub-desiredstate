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

class ApprovalGatePluginTest {

    private static CompositePluginRegistry registry;
    private static MapServiceRegistry services;

    @BeforeAll
    static void setup() {
        registry = new CompositePluginRegistry();
        new AptPluginSource(new ObjectMapper()).populate(registry);
        services = new MapServiceRegistry();
    }

    @Test
    void returnsPendingStatusWithReason() {
        var result = execute(Map.of("reason", "production deployment"));

        assertThat(result).isInstanceOf(Result.Success.class);
        assertThat(result.output()).containsEntry("status", "pending");
        assertThat(result.output()).containsEntry("reason", "production deployment");
    }

    @Test
    void includesApproverWhenSpecified() {
        var result = execute(Map.of(
                "reason", "deploy",
                "approver", "ops-team"));

        assertThat(result.output()).containsEntry("approver", "ops-team");
    }

    @Test
    void usesDefaultReasonWhenNotSpecified() {
        var result = execute(Map.of());

        assertThat(result.output()).containsEntry("reason", "approval required");
        assertThat(result.output()).containsEntry("status", "pending");
    }

    @Test
    void includesGateNameWhenSpecified() {
        var result = execute(Map.of("name", "prod-gate"));

        assertThat(result.output()).containsEntry("gateName", "prod-gate");
    }

    @Test
    void usesDefaultGateNameWhenNotSpecified() {
        var result = execute(Map.of());

        assertThat(result.output()).containsEntry("gateName", "approval-gate");
    }

    private Result execute(Map<String, Object> params) {
        var definition = registry.resolve("approval-gate")
                .orElseThrow(() -> new AssertionError("approval-gate not registered"));
        return definition.action().execute(params, services);
    }
}
