package io.casehub.desiredstate.goal;

import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

public class GoalInvalidationEngine {
    private final GoalInvalidationCheckRegistry checkRegistry;
    private static final double CASCADE_ABORT_THRESHOLD = 0.5;

    public GoalInvalidationEngine(GoalInvalidationCheckRegistry checkRegistry) {
        this.checkRegistry = Objects.requireNonNull(checkRegistry);
    }

    public InvalidationResult invalidate(String changedGoalName,
                                          Resolution oldResolution,
                                          Resolution newResolution,
                                          ResolvedGoalGraph graph) {
        Set<String> invalidated = new LinkedHashSet<>();
        Set<String> visited = new HashSet<>();
        int totalGoals = graph.goals().size();

        Set<String> changedOutputs = computeChangedOutputs(oldResolution, newResolution);

        cascadeForward(changedGoalName, graph, invalidated, visited, totalGoals,
                       changedOutputs, oldResolution.outputValues(), newResolution.outputValues());

        boolean aborted = invalidated.size() > totalGoals * CASCADE_ABORT_THRESHOLD;
        return new InvalidationResult(invalidated, aborted);
    }

    private Set<String> computeChangedOutputs(Resolution oldRes, Resolution newRes) {
        if (!oldRes.selectedGoalName().equals(newRes.selectedGoalName())) {
            Set<String> all = new HashSet<>(oldRes.outputValues().keySet());
            all.addAll(newRes.outputValues().keySet());
            return all.isEmpty() ? null : all;
        }
        Set<String> changed = new HashSet<>();
        Set<String> allKeys = new HashSet<>(oldRes.outputValues().keySet());
        allKeys.addAll(newRes.outputValues().keySet());
        for (String key : allKeys) {
            if (!Objects.equals(oldRes.outputValues().get(key),
                                newRes.outputValues().get(key))) {
                changed.add(key);
            }
        }
        return changed;
    }

    private void cascadeForward(String goalName, ResolvedGoalGraph graph,
                                 Set<String> invalidated, Set<String> visited,
                                 int totalGoals,
                                 Set<String> changedOutputs,
                                 Map<String, Object> oldValues,
                                 Map<String, Object> newValues) {
        if (visited.contains(goalName)) return;
        visited.add(goalName);

        if (invalidated.size() > totalGoals * CASCADE_ABORT_THRESHOLD) return;

        for (GoalEdge edge : graph.consumersOf(goalName)) {
            boolean shouldInvalidate = false;

            for (ConsumedOutput consumed : edge.consumes()) {
                if (changedOutputs != null && !changedOutputs.contains(consumed.outputName())) continue;

                switch (consumed.impact()) {
                    case DESTRUCTIVE -> shouldInvalidate = true;
                    case CHECK -> shouldInvalidate = checkRegistry.isInvalidated(
                            edge.child(), changedOutputs, oldValues, newValues);
                    case NONE -> { /* skip */ }
                }
                if (shouldInvalidate) break;
            }

            if (shouldInvalidate) {
                invalidated.add(edge.child());
                ResolvedGoal resolved = graph.findGoal(edge.child());
                Set<String> childOutputNames = null;
                if (resolved != null && !resolved.definition().outputs().isEmpty()) {
                    childOutputNames = resolved.definition().outputs().stream()
                            .map(GoalOutput::name).collect(Collectors.toSet());
                }
                cascadeForward(edge.child(), graph, invalidated, visited, totalGoals,
                               childOutputNames, Map.of(), Map.of());
            }
        }
    }
}
