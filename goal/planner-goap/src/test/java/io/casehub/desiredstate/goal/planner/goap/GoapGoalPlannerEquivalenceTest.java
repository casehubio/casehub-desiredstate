package io.casehub.desiredstate.goal.planner.goap;

import io.casehub.desiredstate.goal.ConditionProbe;
import io.casehub.desiredstate.goal.GoalDefinition;
import io.casehub.desiredstate.goal.GoalPlanningException;
import io.casehub.desiredstate.goal.GoalRequirement;
import io.casehub.desiredstate.goal.InMemoryGoalRegistry;
import io.casehub.desiredstate.goal.ResolvedGoalGraph;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Runs every BackwardChainingGoalPlannerTest case against GoapGoalPlanner.
 * If all pass, the two implementations are equivalent for non-GOAP goals
 * and GoapGoalPlanner can safely replace BackwardChainingGoalPlanner.
 */
class GoapGoalPlannerEquivalenceTest {

    private final GoapGoalPlanner planner = new GoapGoalPlanner();

    @Test
    void singleGoalAlreadySatisfied() {
        var registry = new InMemoryGoalRegistry();
        registry.register(GoalDefinition.builder("install-cli")
                .satisfiedWhen(List.of(ConditionProbe.of("command-check", Map.of("command", "cli --version"))))
                .build());

        ResolvedGoalGraph graph = planner.plan("install-cli", registry, goal -> true);

        assertThat(graph.goals()).hasSize(1);
        assertThat(graph.goals().getFirst().alreadySatisfied()).isTrue();
    }

    @Test
    void singleGoalNotSatisfied() {
        var registry = new InMemoryGoalRegistry();
        registry.register(GoalDefinition.builder("install-cli").build());

        ResolvedGoalGraph graph = planner.plan("install-cli", registry, goal -> false);

        assertThat(graph.goals()).hasSize(1);
        assertThat(graph.goals().getFirst().alreadySatisfied()).isFalse();
    }

    @Test
    void chainedDependencies() {
        var registry = new InMemoryGoalRegistry();
        registry.register(GoalDefinition.builder("signal-registered")
                .requires(List.of(GoalRequirement.named("signal-cli-running")))
                .build());
        registry.register(GoalDefinition.builder("signal-cli-running")
                .requires(List.of(GoalRequirement.named("signal-cli-installed")))
                .build());
        registry.register(GoalDefinition.builder("signal-cli-installed").build());

        ResolvedGoalGraph graph = planner.plan("signal-registered", registry, goal -> false);

        assertThat(graph.goals()).hasSize(3);
        assertThat(graph.goals().get(0).name()).isEqualTo("signal-cli-installed");
        assertThat(graph.goals().get(1).name()).isEqualTo("signal-cli-running");
        assertThat(graph.goals().get(2).name()).isEqualTo("signal-registered");
        assertThat(graph.dependenciesOf("signal-registered")).containsExactly("signal-cli-running");
        assertThat(graph.dependenciesOf("signal-cli-running")).containsExactly("signal-cli-installed");
    }

    @Test
    void capabilityResolution() {
        var registry = new InMemoryGoalRegistry();
        registry.register(GoalDefinition.builder("need-sms")
                .requires(List.of(GoalRequirement.capability("sms")))
                .build());
        registry.register(GoalDefinition.builder("numbrrs")
                .provides(Set.of("sms"))
                .priority(10)
                .build());
        registry.register(GoalDefinition.builder("twilio")
                .provides(Set.of("sms"))
                .priority(5)
                .build());

        ResolvedGoalGraph graph = planner.plan("need-sms", registry, goal -> false);

        assertThat(graph.goals()).hasSize(2);
        assertThat(graph.goals().get(0).name()).isEqualTo("numbrrs");
        assertThat(graph.dependenciesOf("need-sms")).containsExactly("numbrrs");
    }

    @Test
    void circularDependencyDetected() {
        var registry = new InMemoryGoalRegistry();
        registry.register(GoalDefinition.builder("a")
                .requires(List.of(GoalRequirement.named("b")))
                .build());
        registry.register(GoalDefinition.builder("b")
                .requires(List.of(GoalRequirement.named("a")))
                .build());

        assertThatThrownBy(() -> planner.plan("a", registry, goal -> false))
                .isInstanceOf(GoalPlanningException.class)
                .hasMessageContaining("Circular dependency");
    }

    @Test
    void unknownGoalThrows() {
        var registry = new InMemoryGoalRegistry();

        assertThatThrownBy(() -> planner.plan("missing", registry, goal -> false))
                .isInstanceOf(GoalPlanningException.class)
                .hasMessageContaining("Unknown goal");
    }

    @Test
    void satisfiedDependencySkipsSubtree() {
        var registry = new InMemoryGoalRegistry();
        registry.register(GoalDefinition.builder("top")
                .requires(List.of(GoalRequirement.named("dep")))
                .build());
        registry.register(GoalDefinition.builder("dep")
                .requires(List.of(GoalRequirement.named("deep")))
                .build());
        registry.register(GoalDefinition.builder("deep").build());

        Set<String> satisfied = Set.of("dep");
        ResolvedGoalGraph graph = planner.plan("top", registry,
                goal -> satisfied.contains(goal.name()));

        assertThat(graph.goals()).hasSize(3);
        assertThat(graph.goals().stream().filter(g -> g.name().equals("dep"))
                .findFirst().orElseThrow().alreadySatisfied()).isTrue();
    }
}
