package io.casehub.desiredstate.goal.playbook;

import io.casehub.desiredstate.goal.AchieveAction;
import io.casehub.desiredstate.goal.GoalDefinition;
import io.casehub.desiredstate.goal.GoalRequirement;
import io.casehub.desiredstate.goal.ResolvedGoal;
import io.casehub.desiredstate.goal.ResolvedGoalGraph;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class GoalPreFlightAdapterTest {

    private final GoalPreFlightAdapter adapter = new GoalPreFlightAdapter();

    @Test
    void producesStepsForUnsatisfiedGoals() {
        ResolvedGoalGraph graph = new ResolvedGoalGraph(
                List.of(
                        new ResolvedGoal(GoalDefinition.builder("install")
                                .achieve(List.of(AchieveAction.of("process",
                                        Map.of("command", "brew install tool"))))
                                .build(), false),
                        new ResolvedGoal(GoalDefinition.builder("configure")
                                .achieve(List.of(AchieveAction.of("file-write",
                                        Map.of("path", "/etc/config"))))
                                .build(), false)),
                Map.of("configure", Set.of("install")));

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
                                .achieve(List.of(AchieveAction.of("noop")))
                                .build(), true),
                        new ResolvedGoal(GoalDefinition.builder("needs-work")
                                .achieve(List.of(AchieveAction.of("process",
                                        Map.of("command", "do-work"))))
                                .build(), false)),
                Map.of());

        PreFlightSequence seq = adapter.adapt(graph);

        assertThat(seq.size()).isEqualTo(1);
        assertThat(seq.steps().getFirst().goalName()).isEqualTo("needs-work");
    }

    @Test
    void preservesConditionalAchieveActions() {
        ResolvedGoalGraph graph = new ResolvedGoalGraph(
                List.of(new ResolvedGoal(GoalDefinition.builder("install")
                        .achieve(List.of(
                                AchieveAction.conditional("${platform.os} == 'macos'",
                                        "process", Map.of("command", "brew install")),
                                AchieveAction.conditional("${platform.os} == 'linux'",
                                        "process", Map.of("command", "apt install"))))
                        .build(), false)),
                Map.of());

        PreFlightSequence seq = adapter.adapt(graph);

        assertThat(seq.size()).isEqualTo(2);
        assertThat(seq.steps().get(0).condition()).isEqualTo("${platform.os} == 'macos'");
        assertThat(seq.steps().get(1).condition()).isEqualTo("${platform.os} == 'linux'");
    }

    @Test
    void emptySequenceWhenAllSatisfied() {
        ResolvedGoalGraph graph = new ResolvedGoalGraph(
                List.of(new ResolvedGoal(GoalDefinition.builder("done")
                        .achieve(List.of(AchieveAction.of("noop")))
                        .build(), true)),
                Map.of());

        PreFlightSequence seq = adapter.adapt(graph);

        assertThat(seq.isEmpty()).isTrue();
    }
}
