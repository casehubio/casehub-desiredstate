package io.casehub.desiredstate.goal;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class ResolvedGoalGraphTest {

    @Test
    void emptyGraphIsEmpty() {
        var graph = ResolvedGoalGraph.empty();

        assertThat(graph.isEmpty()).isTrue();
        assertThat(graph.goals()).isEmpty();
        assertThat(graph.edges()).isEmpty();
    }

    @Test
    void nonEmptyGraphIsNotEmpty() {
        var goal = new ResolvedGoal(
                GoalDefinition.builder("install-db").build(), false);
        var graph = new ResolvedGoalGraph(List.of(goal), List.of());

        assertThat(graph.isEmpty()).isFalse();
    }

    @Test
    void unsatisfiedFiltersOutSatisfiedGoals() {
        var unsatisfied = new ResolvedGoal(
                GoalDefinition.builder("install-db").build(), false);
        var satisfied = new ResolvedGoal(
                GoalDefinition.builder("install-cache").build(), true);
        var graph = new ResolvedGoalGraph(List.of(unsatisfied, satisfied), List.of());

        assertThat(graph.unsatisfied()).hasSize(1)
                .extracting(r -> r.definition().name())
                .containsExactly("install-db");
    }

    @Test
    void allSatisfiedReturnsEmptyUnsatisfied() {
        var satisfied = new ResolvedGoal(
                GoalDefinition.builder("goal").build(), true);
        var graph = new ResolvedGoalGraph(List.of(satisfied), List.of());

        assertThat(graph.unsatisfied()).isEmpty();
    }

    @Test
    void dependenciesOfReturnsKnownDependencies() {
        var graph = new ResolvedGoalGraph(
                List.of(),
                List.of(
                        new GoalEdge("install-db", "web-server", GoalRequirement.named("install-db")),
                        new GoalEdge("install-cache", "web-server", GoalRequirement.named("install-cache"))));

        assertThat(graph.dependenciesOf("web-server"))
                .containsExactlyInAnyOrder("install-db", "install-cache");
    }

    @Test
    void dependenciesOfReturnsEmptyForUnknownGoal() {
        var graph = new ResolvedGoalGraph(List.of(), List.of());

        assertThat(graph.dependenciesOf("unknown")).isEmpty();
    }

    @Test
    void consumersOfReturnsEdgesWhereGoalIsParent() {
        var edges = List.of(
                new GoalEdge("a", "b", GoalRequirement.named("a", List.of(
                        new ConsumedOutput("port", ImpactKind.DESTRUCTIVE)))));
        var graph = new ResolvedGoalGraph(
                List.of(new ResolvedGoal(GoalDefinition.builder("a").build(), true),
                        new ResolvedGoal(GoalDefinition.builder("b").build(), false)),
                edges);
        assertThat(graph.consumersOf("a")).hasSize(1);
        assertThat(graph.consumersOf("a").getFirst().child()).isEqualTo("b");
        assertThat(graph.consumersOf("b")).isEmpty();
    }

    @Test
    void findGoalReturnsMatchingGoal() {
        var graph = new ResolvedGoalGraph(
                List.of(new ResolvedGoal(GoalDefinition.builder("a").build(), true),
                        new ResolvedGoal(GoalDefinition.builder("b").build(), false)),
                List.of());
        assertThat(graph.findGoal("a")).isNotNull();
        assertThat(graph.findGoal("a").name()).isEqualTo("a");
        assertThat(graph.findGoal("nonexistent")).isNull();
    }
}
