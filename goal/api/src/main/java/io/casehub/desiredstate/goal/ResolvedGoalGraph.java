package io.casehub.desiredstate.goal;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public record ResolvedGoalGraph(
        List<ResolvedGoal> goals,
        Map<String, Set<String>> dependencies) {

    public ResolvedGoalGraph {
        Objects.requireNonNull(goals, "goals must not be null");
        goals = List.copyOf(goals);
        if (dependencies == null) dependencies = Map.of();
        dependencies = Map.copyOf(dependencies);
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
        return dependencies.getOrDefault(goalName, Set.of());
    }

    public static ResolvedGoalGraph empty() {
        return new ResolvedGoalGraph(List.of(), Map.of());
    }
}
