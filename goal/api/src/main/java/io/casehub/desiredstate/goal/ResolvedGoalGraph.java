package io.casehub.desiredstate.goal;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

public record ResolvedGoalGraph(
        List<ResolvedGoal> goals,
        List<GoalEdge> edges,
        Map<String, List<GoalOutput>> goalOutputs) {

    public ResolvedGoalGraph(List<ResolvedGoal> goals, List<GoalEdge> edges) {
        this(goals, edges, Map.of());
    }

    public ResolvedGoalGraph {
        Objects.requireNonNull(goals, "goals must not be null");
        goals = List.copyOf(goals);
        if (edges == null) edges = List.of();
        edges = List.copyOf(edges);
        if (goalOutputs == null) goalOutputs = Map.of();
        goalOutputs = Map.copyOf(goalOutputs);
    }

    public boolean isEmpty() {
        return goals.isEmpty();
    }

    public List<ResolvedGoal> unsatisfied() {
        return goals.stream()
                .filter(g -> !g.alreadySatisfied())
                .toList();
    }

    public Set<String> dependenciesOf(String goalName) {
        return edges.stream()
                .filter(e -> e.child().equals(goalName))
                .map(GoalEdge::parent)
                .collect(Collectors.toUnmodifiableSet());
    }

    public List<GoalEdge> consumersOf(String goalName) {
        return edges.stream()
                .filter(e -> e.parent().equals(goalName))
                .toList();
    }

    public ResolvedGoal findGoal(String goalName) {
        return goals.stream()
                .filter(g -> g.name().equals(goalName))
                .findFirst().orElse(null);
    }

    public static ResolvedGoalGraph empty() {
        return new ResolvedGoalGraph(List.of(), List.of());
    }
}
