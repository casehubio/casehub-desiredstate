package io.casehub.desiredstate.goal.adapter;

import io.casehub.desiredstate.api.DeprovisionContext;
import io.casehub.desiredstate.api.DeprovisionResult;
import io.casehub.desiredstate.api.DesiredNode;
import io.casehub.desiredstate.api.HumanGating;
import io.casehub.desiredstate.api.NodeId;
import io.casehub.desiredstate.api.DesiredStateGraph;
import io.casehub.desiredstate.api.ProvisionContext;
import io.casehub.desiredstate.api.ProvisionResult;
import io.casehub.desiredstate.goal.GoalDefinition;
import io.casehub.desiredstate.runtime.DefaultDesiredStateGraphFactory;
import io.casehub.yaml.core.resolver.VariableResolver;
import io.casehub.yaml.plugin.api.Result;
import io.casehub.yaml.step.catalog.ResolvedStep;
import io.casehub.yaml.step.eval.StepRunner;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class GoalNodeProvisionerTest {

    private static final DesiredStateGraph EMPTY_GRAPH = new DefaultDesiredStateGraphFactory().empty();

    private GoalNodeProvisioner provisioner;
    private List<ResolvedStep> executedSteps;

    @BeforeEach
    void setUp() {
        executedSteps = new ArrayList<>();
        StepRunner runner = (step, resolver) -> {
            executedSteps.add(step);
            return Result.of(Map.of());
        };
        provisioner = new GoalNodeProvisioner(runner);
    }

    @Test
    void provision_executesAchieveSteps() {
        ResolvedStep step = new ResolvedStep.PluginStep(
                "shell", "run", Map.of("command", "echo hi"), Map.of());
        GoalDefinition def = GoalDefinition.builder("goal-a")
                .achieve(List.of(step))
                .build();
        GoalNodeSpec spec = new GoalNodeSpec(def);
        DesiredNode node = new DesiredNode(NodeId.of("goal-a"), spec, HumanGating.NONE);

        ProvisionResult result = provisioner.provision(node,
                new ProvisionContext("tenant-1", EMPTY_GRAPH));

        assertThat(result).isInstanceOf(ProvisionResult.Success.class);
        assertThat(executedSteps).isNotEmpty();
    }

    @Test
    void provision_returnsAlreadyConvergedWhenNoAchieveSteps() {
        GoalDefinition def = GoalDefinition.builder("goal-a").build();
        GoalNodeSpec spec = new GoalNodeSpec(def);
        DesiredNode node = new DesiredNode(NodeId.of("goal-a"), spec, HumanGating.NONE);

        ProvisionResult result = provisioner.provision(node,
                new ProvisionContext("tenant-1", EMPTY_GRAPH));

        assertThat(result).isInstanceOf(ProvisionResult.AlreadyConverged.class);
    }

    @Test
    void provision_returnsFailedWhenStepFails() {
        StepRunner failRunner = (step, resolver) -> Result.failed("step error");
        GoalNodeProvisioner failProvisioner = new GoalNodeProvisioner(failRunner);

        ResolvedStep step = new ResolvedStep.PluginStep(
                "shell", "run", Map.of("command", "fail"), Map.of());
        GoalDefinition def = GoalDefinition.builder("goal-a")
                .achieve(List.of(step))
                .build();
        GoalNodeSpec spec = new GoalNodeSpec(def);
        DesiredNode node = new DesiredNode(NodeId.of("goal-a"), spec, HumanGating.NONE);

        ProvisionResult result = failProvisioner.provision(node,
                new ProvisionContext("tenant-1", EMPTY_GRAPH));

        assertThat(result).isInstanceOf(ProvisionResult.Failed.class);
    }

    @Test
    void deprovision_executesRollbackSteps() {
        ResolvedStep step = new ResolvedStep.PluginStep(
                "json-rpc", "unregister", Map.of("method", "unregister"), Map.of());
        GoalDefinition def = GoalDefinition.builder("goal-a")
                .rollback(List.of(step))
                .build();
        GoalNodeSpec spec = new GoalNodeSpec(def, Map.of("number", "+1234"));
        DesiredNode node = new DesiredNode(NodeId.of("goal-a"), spec, HumanGating.NONE);

        DeprovisionResult result = provisioner.deprovision(node,
                new DeprovisionContext("tenant-1", EMPTY_GRAPH));

        assertThat(result).isInstanceOf(DeprovisionResult.Success.class);
        assertThat(executedSteps).isNotEmpty();
    }

    @Test
    void deprovision_succeedsWhenRollbackEmpty() {
        GoalDefinition def = GoalDefinition.builder("goal-a").build();
        GoalNodeSpec spec = new GoalNodeSpec(def);
        DesiredNode node = new DesiredNode(NodeId.of("goal-a"), spec, HumanGating.NONE);

        DeprovisionResult result = provisioner.deprovision(node,
                new DeprovisionContext("tenant-1", EMPTY_GRAPH));

        assertThat(result).isInstanceOf(DeprovisionResult.Success.class);
        assertThat(executedSteps).isEmpty();
    }

    @Test
    void deprovision_returnsFailedWhenRollbackThrowsException() {
        StepRunner failingRunner = (step, resolver) -> {
            throw new RuntimeException("network error");
        };
        GoalNodeProvisioner failProvisioner = new GoalNodeProvisioner(failingRunner);

        ResolvedStep step = new ResolvedStep.PluginStep(
                "json-rpc", "unregister", Map.of(), Map.of());
        GoalDefinition def = GoalDefinition.builder("goal-a")
                .rollback(List.of(step))
                .build();
        GoalNodeSpec spec = new GoalNodeSpec(def, Map.of("number", "+1234"));
        DesiredNode node = new DesiredNode(NodeId.of("goal-a"), spec, HumanGating.NONE);

        DeprovisionResult result = failProvisioner.deprovision(node,
                new DeprovisionContext("tenant-1", EMPTY_GRAPH));

        assertThat(result).isInstanceOf(DeprovisionResult.Failed.class);
        assertThat(((DeprovisionResult.Failed) result).reason()).contains("network error");
    }

    @Test
    void deprovision_returnsFailedWhenRollbackStepReturnsFailure() {
        StepRunner failRunner = (step, resolver) -> Result.failed("rollback step error");
        GoalNodeProvisioner failProvisioner = new GoalNodeProvisioner(failRunner);

        ResolvedStep step = new ResolvedStep.PluginStep(
                "json-rpc", "unregister", Map.of(), Map.of());
        GoalDefinition def = GoalDefinition.builder("goal-a")
                .rollback(List.of(step))
                .build();
        GoalNodeSpec spec = new GoalNodeSpec(def, Map.of("number", "+1234"));
        DesiredNode node = new DesiredNode(NodeId.of("goal-a"), spec, HumanGating.NONE);

        DeprovisionResult result = failProvisioner.deprovision(node,
                new DeprovisionContext("tenant-1", EMPTY_GRAPH));

        assertThat(result).isInstanceOf(DeprovisionResult.Failed.class);
        assertThat(((DeprovisionResult.Failed) result).reason()).contains("rollback step error");
    }

    @Test
    void deprovision_passesResolvedOutputsAsVariables() {
        AtomicReference<VariableResolver> capturedResolver = new AtomicReference<>();
        StepRunner capturingRunner = (step, resolver) -> {
            capturedResolver.set(resolver);
            return Result.of(Map.of());
        };
        GoalNodeProvisioner capturingProvisioner = new GoalNodeProvisioner(capturingRunner);

        ResolvedStep step = new ResolvedStep.PluginStep(
                "json-rpc", "unregister", Map.of("account", "${var.number}"), Map.of());
        GoalDefinition def = GoalDefinition.builder("goal-a")
                .rollback(List.of(step))
                .build();
        GoalNodeSpec spec = new GoalNodeSpec(def, Map.of("number", "+1234"));
        DesiredNode node = new DesiredNode(NodeId.of("goal-a"), spec, HumanGating.NONE);

        capturingProvisioner.deprovision(node, new DeprovisionContext("tenant-1", EMPTY_GRAPH));

        assertThat(capturedResolver.get()).isNotNull();
        String resolved = capturedResolver.get().resolveString("${var.number}", "test");
        assertThat(resolved).isEqualTo("+1234");
    }

    @Test
    void handledTypes_returnsGoalNodeType() {
        assertThat(provisioner.handledTypes()).containsExactly(GoalNodeSpec.GOAL_NODE_TYPE);
    }

    @Test
    void deprovision_callbackInvokedForEachStep() {
        List<String> callbackLog = new ArrayList<>();
        RollbackStepCallback callback = (nodeId, stepIndex, stepType, success, error, duration) ->
                callbackLog.add(stepIndex + ":" + success);
        GoalNodeProvisioner callbackProvisioner = new GoalNodeProvisioner(
                (step, resolver) -> Result.of(Map.of()), callback);

        ResolvedStep step1 = new ResolvedStep.PluginStep("shell", "run", Map.of(), Map.of());
        ResolvedStep step2 = new ResolvedStep.PluginStep("json-rpc", "call", Map.of(), Map.of());
        GoalDefinition def = GoalDefinition.builder("goal-a")
                .rollback(List.of(step1, step2))
                .build();
        GoalNodeSpec spec = new GoalNodeSpec(def, Map.of("key", "val"));
        DesiredNode node = new DesiredNode(NodeId.of("goal-a"), spec, HumanGating.NONE);

        DeprovisionResult result = callbackProvisioner.deprovision(node,
                new DeprovisionContext("tenant-1", EMPTY_GRAPH));

        assertThat(result).isInstanceOf(DeprovisionResult.Success.class);
        assertThat(callbackLog).containsExactly("0:true", "1:true");
    }

    @Test
    void deprovision_callbackReportsFailedStep() {
        List<String> callbackLog = new ArrayList<>();
        RollbackStepCallback callback = (nodeId, stepIndex, stepType, success, error, duration) ->
                callbackLog.add(stepIndex + ":" + success + ":" + (error != null ? error : ""));

        int[] callCount = {0};
        StepRunner mixedRunner = (step, resolver) -> {
            callCount[0]++;
            if (callCount[0] == 2) return Result.failed("step 2 error");
            return Result.of(Map.of());
        };
        GoalNodeProvisioner callbackProvisioner = new GoalNodeProvisioner(mixedRunner, callback);

        ResolvedStep step1 = new ResolvedStep.PluginStep("shell", "run", Map.of(), Map.of());
        ResolvedStep step2 = new ResolvedStep.PluginStep("json-rpc", "call", Map.of(), Map.of());
        ResolvedStep step3 = new ResolvedStep.PluginStep("shell", "cleanup", Map.of(), Map.of());
        GoalDefinition def = GoalDefinition.builder("goal-a")
                .rollback(List.of(step1, step2, step3))
                .build();
        GoalNodeSpec spec = new GoalNodeSpec(def, Map.of("key", "val"));
        DesiredNode node = new DesiredNode(NodeId.of("goal-a"), spec, HumanGating.NONE);

        DeprovisionResult result = callbackProvisioner.deprovision(node,
                new DeprovisionContext("tenant-1", EMPTY_GRAPH));

        assertThat(result).isInstanceOf(DeprovisionResult.Failed.class);
        assertThat(((DeprovisionResult.Failed) result).reason()).isEqualTo("step 2 error");
        assertThat(callbackLog).containsExactly("0:true:", "1:false:step 2 error", "2:true:");
    }

    @Test
    void deprovision_callbackReportsStepType() {
        List<String> stepTypes = new ArrayList<>();
        RollbackStepCallback callback = (nodeId, stepIndex, stepType, success, error, duration) ->
                stepTypes.add(stepType);
        GoalNodeProvisioner callbackProvisioner = new GoalNodeProvisioner(
                (step, resolver) -> Result.of(Map.of()), callback);

        ResolvedStep step = new ResolvedStep.PluginStep("shell", "run", Map.of(), Map.of());
        GoalDefinition def = GoalDefinition.builder("goal-a")
                .rollback(List.of(step))
                .build();
        GoalNodeSpec spec = new GoalNodeSpec(def, Map.of());
        DesiredNode node = new DesiredNode(NodeId.of("goal-a"), spec, HumanGating.NONE);

        callbackProvisioner.deprovision(node, new DeprovisionContext("tenant-1", EMPTY_GRAPH));

        assertThat(stepTypes).containsExactly("shell:run");
    }
}
