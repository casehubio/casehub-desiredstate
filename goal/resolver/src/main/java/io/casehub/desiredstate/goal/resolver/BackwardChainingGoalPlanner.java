package io.casehub.desiredstate.goal.resolver;

import io.casehub.desiredstate.goal.GoalDefinition;
import io.casehub.desiredstate.goal.GoalPlanner;
import io.casehub.desiredstate.goal.GoalPlanningException;
import io.casehub.desiredstate.goal.GoalRegistry;
import io.casehub.desiredstate.goal.GoalRequirement;
import io.casehub.desiredstate.goal.GoalStateEvaluator;
import io.casehub.desiredstate.goal.ResolvedGoal;
import io.casehub.desiredstate.goal.ResolvedGoalGraph;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class BackwardChainingGoalPlanner implements GoalPlanner {

    @Override
    public ResolvedGoalGraph plan(String targetGoal, GoalRegistry registry, GoalStateEvaluator state) {
        List<ResolvedGoal> resolved = new ArrayList<>();
        Map<String, Set<String>> dependencies = new HashMap<>();
        Set<String> visited = new LinkedHashSet<>();

        resolve(targetGoal, registry, state, visited, resolved, dependencies);

        return new ResolvedGoalGraph(resolved, dependencies);
    }

    private void resolve(String goalName, GoalRegistry registry, GoalStateEvaluator state,
                         Set<String> visited, List<ResolvedGoal> resolved,
                         Map<String, Set<String>> dependencies) {

        if (resolved.stream().anyMatch(g -> g.name().equals(goalName))) {
            return;
        }

        GoalDefinition goal = registry.resolve(goalName)
                .orElseThrow(() -> new GoalPlanningException(goalName,
                        "Unknown goal: " + goalName));

        if (visited.contains(goalName)) {
            throw new GoalPlanningException(goalName,
                    "Circular dependency detected: " + String.join(" -> ", visited) + " -> " + goalName);
        }
        visited.add(goalName);

        boolean satisfied = state.isSatisfied(goal);

        Set<String> deps = new HashSet<>();
        for (GoalRequirement req : goal.requires()) {
            switch (req) {
                case GoalRequirement.Named named -> {
                    deps.add(named.goalName());
                    resolve(named.goalName(), registry, state, visited, resolved, dependencies);
                }
                case GoalRequirement.Capability cap -> {
                    GoalDefinition provider = resolveCapability(cap, registry, state);
                    if (provider != null) {
                        deps.add(provider.name());
                        resolve(provider.name(), registry, state, visited, resolved, dependencies);
                    }
                }
            }
        }

        if (!deps.isEmpty()) {
            dependencies.put(goalName, Set.copyOf(deps));
        }

        resolved.add(new ResolvedGoal(goal, satisfied));
        visited.remove(goalName);
    }

    private GoalDefinition resolveCapability(GoalRequirement.Capability cap,
                                             GoalRegistry registry,
                                             GoalStateEvaluator state) {
        List<GoalDefinition> providers = registry.findByCapability(cap.name());
        if (cap.sub() != null) {
            providers = providers.stream()
                    .filter(g -> g.provides().contains(cap.name() + "/" + cap.sub()))
                    .toList();
        }
        if (providers.isEmpty()) {
            throw new GoalPlanningException(cap.name(),
                    "No provider found for capability: " + cap.name()
                    + (cap.sub() != null ? "/" + cap.sub() : ""));
        }
        for (GoalDefinition provider : providers) {
            if (state.isSatisfied(provider)) {
                return provider;
            }
        }
        return providers.getFirst();
    }
}
