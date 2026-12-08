package io.casehub.desiredstate.goal.playbook;

import io.casehub.desiredstate.goal.GoalDefinition;
import io.casehub.desiredstate.goal.ResolvedGoal;
import io.casehub.desiredstate.goal.ResolvedGoalGraph;
import io.casehub.yaml.step.catalog.ResolvedStep;
import org.junit.jupiter.api.Test;

import io.casehub.desiredstate.goal.GoalEdge;
import io.casehub.desiredstate.goal.GoalRequirement;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class GoalPreFlightAdapterTest {

    private final GoalPreFlightAdapter adapter = new GoalPreFlightAdapter();

    @Test
    void producesStepsForUnsatisfiedGoals() {
        ResolvedGoalGraph graph = new ResolvedGoalGraph(
                List.of(
                        new ResolvedGoal(GoalDefinition.builder("install")
                                .achieve(List.of(step("process",
                                        Map.of("command", "brew install tool"))))
                                .build(), false),
                        new ResolvedGoal(GoalDefinition.builder("configure")
                                .achieve(List.of(step("file-write",
                                        Map.of("path", "/etc/config"))))
                                .build(), false)),
                List.of(new GoalEdge("install", "configure", GoalRequirement.named("install"))));

        PreFlightSequence seq = adapter.adapt(graph);

        assertThat(seq.size()).isEqualTo(2);
        assertThat(seq.steps().get(0).goalName()).isEqualTo("install");
        assertThat(seq.steps().get(0).stepType()).isEqualTo("process");
        assertThat(seq.steps().get(1).goalName()).isEqualTo("configure");
    }

    @Test
    void skipsSatisfiedGoals() {
        ResolvedGoalGraph graph = new ResolvedGoalGraph(
                List.of(
                        new ResolvedGoal(GoalDefinition.builder("already-done")
                                .achieve(List.of(step("noop", Map.of())))
                                .build(), true),
                        new ResolvedGoal(GoalDefinition.builder("needs-work")
                                .achieve(List.of(step("process",
                                        Map.of("command", "do-work"))))
                                .build(), false)),
                List.of());

        PreFlightSequence seq = adapter.adapt(graph);

        assertThat(seq.size()).isEqualTo(1);
        assertThat(seq.steps().getFirst().goalName()).isEqualTo("needs-work");
    }

    @Test
    void preservesWhenDecoratorAsCondition() {
        ResolvedGoalGraph graph = new ResolvedGoalGraph(
                List.of(new ResolvedGoal(GoalDefinition.builder("install")
                        .achieve(List.of(
                                conditionalStep("${platform.os} == 'macos'",
                                        "process", Map.of("command", "brew install")),
                                conditionalStep("${platform.os} == 'linux'",
                                        "process", Map.of("command", "apt install"))))
                        .build(), false)),
                List.of());

        PreFlightSequence seq = adapter.adapt(graph);

        assertThat(seq.size()).isEqualTo(2);
        assertThat(seq.steps().get(0).condition()).isEqualTo("${platform.os} == 'macos'");
        assertThat(seq.steps().get(1).condition()).isEqualTo("${platform.os} == 'linux'");
    }

    @Test
    void adaptRootsReturnsOnlyRootGoalSteps() {
        ResolvedGoalGraph graph = new ResolvedGoalGraph(
                List.of(
                        new ResolvedGoal(GoalDefinition.builder("install")
                                .achieve(List.of(step("process",
                                        Map.of("command", "brew install tool"))))
                                .build(), false),
                        new ResolvedGoal(GoalDefinition.builder("configure")
                                .requires(List.of(GoalRequirement.named("install")))
                                .achieve(List.of(step("file-write",
                                        Map.of("path", "/etc/config"))))
                                .build(), false)),
                List.of(new GoalEdge("install", "configure", GoalRequirement.named("install"))));

        PreFlightSequence seq = adapter.adaptRoots(graph);

        assertThat(seq.size()).isEqualTo(1);
        assertThat(seq.steps().getFirst().goalName()).isEqualTo("install");
    }

    @Test
    void adaptRootsReturnsMultipleRoots() {
        ResolvedGoalGraph graph = new ResolvedGoalGraph(
                List.of(
                        new ResolvedGoal(GoalDefinition.builder("a")
                                .achieve(List.of(step("process", Map.of("cmd", "a"))))
                                .build(), false),
                        new ResolvedGoal(GoalDefinition.builder("b")
                                .achieve(List.of(step("process", Map.of("cmd", "b"))))
                                .build(), false),
                        new ResolvedGoal(GoalDefinition.builder("c")
                                .requires(List.of(GoalRequirement.named("a"), GoalRequirement.named("b")))
                                .achieve(List.of(step("process", Map.of("cmd", "c"))))
                                .build(), false)),
                List.of(
                        new GoalEdge("a", "c", GoalRequirement.named("a")),
                        new GoalEdge("b", "c", GoalRequirement.named("b"))));

        PreFlightSequence seq = adapter.adaptRoots(graph);

        assertThat(seq.size()).isEqualTo(2);
        assertThat(seq.steps()).extracting(PreFlightStep::goalName)
                .containsExactlyInAnyOrder("a", "b");
    }

    @Test
    void adaptRootsSkipsSatisfiedGoals() {
        ResolvedGoalGraph graph = new ResolvedGoalGraph(
                List.of(
                        new ResolvedGoal(GoalDefinition.builder("a")
                                .achieve(List.of(step("process", Map.of("cmd", "a"))))
                                .build(), true),
                        new ResolvedGoal(GoalDefinition.builder("b")
                                .requires(List.of(GoalRequirement.named("a")))
                                .achieve(List.of(step("process", Map.of("cmd", "b"))))
                                .build(), false)),
                List.of(new GoalEdge("a", "b", GoalRequirement.named("a"))));

        PreFlightSequence seq = adapter.adaptRoots(graph);

        assertThat(seq.size()).isEqualTo(1);
        assertThat(seq.steps().getFirst().goalName()).isEqualTo("b");
    }

    @Test
    void emptySequenceWhenAllSatisfied() {
        ResolvedGoalGraph graph = new ResolvedGoalGraph(
                List.of(new ResolvedGoal(GoalDefinition.builder("done")
                        .achieve(List.of(step("noop", Map.of())))
                        .build(), true)),
                List.of());

        PreFlightSequence seq = adapter.adapt(graph);

        assertThat(seq.isEmpty()).isTrue();
    }

    @Test
    void extractsOnFailureAsFailureHandler() {
        var onFailure = Map.<String, Object>of(
                "request-intervention", Map.of("reason", "CAPTCHA required"));
        var pluginStep = new ResolvedStep.PluginStep(
                "register", "json-rpc",
                Map.of("method", "register"),
                Map.of("on-failure", onFailure));

        ResolvedGoalGraph graph = new ResolvedGoalGraph(
                List.of(new ResolvedGoal(GoalDefinition.builder("test-goal")
                        .achieve(List.of(pluginStep))
                        .build(), false)),
                List.of());
        PreFlightSequence seq = adapter.adapt(graph);

        assertThat(seq.steps()).hasSize(1);
        var step = seq.steps().get(0);
        assertThat(step.failureHandler()).isNotNull();
        assertThat(step.failureHandler().stepType()).isEqualTo("request-intervention");
        assertThat(step.failureHandler().params()).containsEntry("reason", "CAPTCHA required");
    }

    @Test
    void noOnFailureProducesNullHandler() {
        ResolvedGoalGraph graph = new ResolvedGoalGraph(
                List.of(new ResolvedGoal(GoalDefinition.builder("test-goal")
                        .achieve(List.of(step("command-check", Map.of("command", "which signal-cli"))))
                        .build(), false)),
                List.of());
        PreFlightSequence seq = adapter.adapt(graph);

        assertThat(seq.steps()).hasSize(1);
        assertThat(seq.steps().get(0).failureHandler()).isNull();
    }

    private static ResolvedStep step(String name, Map<String, Object> params) {
        return new ResolvedStep.PluginStep(name, name, Map.copyOf(params), Map.of());
    }

    private static ResolvedStep conditionalStep(String condition, String name, Map<String, Object> params) {
        return new ResolvedStep.PluginStep(name, name, Map.copyOf(params), Map.of("when", condition));
    }
}
