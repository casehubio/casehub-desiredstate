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
    void emptySequenceWhenAllSatisfied() {
        ResolvedGoalGraph graph = new ResolvedGoalGraph(
                List.of(new ResolvedGoal(GoalDefinition.builder("done")
                        .achieve(List.of(step("noop", Map.of())))
                        .build(), true)),
                List.of());

        PreFlightSequence seq = adapter.adapt(graph);

        assertThat(seq.isEmpty()).isTrue();
    }

    private static ResolvedStep step(String name, Map<String, Object> params) {
        return new ResolvedStep.PluginStep(name, name, Map.copyOf(params), Map.of());
    }

    private static ResolvedStep conditionalStep(String condition, String name, Map<String, Object> params) {
        return new ResolvedStep.PluginStep(name, name, Map.copyOf(params), Map.of("when", condition));
    }
}
