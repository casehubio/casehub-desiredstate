package io.casehub.desiredstate.goal;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class ResolvedGoalGraphTest {

    @Test
    void emptyGraphIsEmpty() {
        var graph = ResolvedGoalGraph.empty();

        assertThat(graph.isEmpty()).isTrue();
        assertThat(graph.goals()).isEmpty();
        assertThat(graph.dependencies()).isEmpty();
    }

    @Test
    void nonEmptyGraphIsNotEmpty() {
        var goal = new ResolvedGoal(
                GoalDefinition.builder("install-db").build(), false);
        var graph = new ResolvedGoalGraph(List.of(goal), Map.of());

        assertThat(graph.isEmpty()).isFalse();
    }

    @Test
    void unsatisfiedFiltersOutSatisfiedGoals() {
        var unsatisfied = new ResolvedGoal(
                GoalDefinition.builder("install-db").build(), false);
        var satisfied = new ResolvedGoal(
                GoalDefinition.builder("install-cache").build(), true);
        var graph = new ResolvedGoalGraph(List.of(unsatisfied, satisfied), Map.of());

        assertThat(graph.unsatisfied()).hasSize(1)
                .extracting(r -> r.definition().name())
                .containsExactly("install-db");
    }

    @Test
    void allSatisfiedReturnsEmptyUnsatisfied() {
        var satisfied = new ResolvedGoal(
                GoalDefinition.builder("goal").build(), true);
        var graph = new ResolvedGoalGraph(List.of(satisfied), Map.of());

        assertThat(graph.unsatisfied()).isEmpty();
    }

    @Test
    void dependenciesOfReturnsKnownDependencies() {
        var graph = new ResolvedGoalGraph(
                List.of(),
                Map.of("web-server", Set.of("install-db", "install-cache")));

        assertThat(graph.dependenciesOf("web-server"))
                .containsExactlyInAnyOrder("install-db", "install-cache");
    }

    @Test
    void dependenciesOfReturnsEmptyForUnknownGoal() {
        var graph = new ResolvedGoalGraph(List.of(), Map.of());

        assertThat(graph.dependenciesOf("unknown")).isEmpty();
    }
}
