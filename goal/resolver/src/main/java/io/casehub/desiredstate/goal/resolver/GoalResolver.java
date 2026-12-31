/*
 * Copyright 2026-Present The Case Hub Authors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.casehub.desiredstate.goal.resolver;

import io.casehub.desiredstate.goal.GoalDefinition;
import io.casehub.desiredstate.goal.GoalEdge;
import io.casehub.desiredstate.goal.GoalPlanner;
import io.casehub.desiredstate.goal.GoalPlanningException;
import io.casehub.desiredstate.goal.GoalRegistry;
import io.casehub.desiredstate.goal.GoalRequirement;
import io.casehub.desiredstate.goal.GoalResolutionStore;
import io.casehub.desiredstate.goal.GoalStateEvaluator;
import io.casehub.desiredstate.goal.ResolvedGoal;
import io.casehub.desiredstate.goal.ResolvedGoalGraph;
import io.casehub.desiredstate.goal.resolver.goap.GoapAction;
import io.casehub.desiredstate.goal.resolver.goap.GoapPlanner;
import io.casehub.desiredstate.goal.resolver.goap.GoapWorldState;
import io.casehub.desiredstate.goal.resolver.goap.PlannerConfig;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class GoalResolver implements GoalPlanner {
    private final GoalResolutionStore resolutionStore;

    public GoalResolver() {
        this(null);
    }

    public GoalResolver(GoalResolutionStore resolutionStore) {
        this.resolutionStore = resolutionStore;
    }

    static GoapAction toGoapAction(GoalDefinition goal) {
        Map<String, Object> meta = goal.metadata();

        @SuppressWarnings("unchecked")
        Map<String, Boolean> effects =
                meta.containsKey("effect")
                ? (Map<String, Boolean>) meta.get("effect")
                : Map.of(goal.name(), true);

        Map<String, Boolean> preconditions = new HashMap<>();
        for (GoalRequirement req : goal.requires()) {
            if (req instanceof GoalRequirement.Named named) {
                preconditions.put(named.goalName(), true);
            }
        }
        if (meta.containsKey("precondition")) {
            @SuppressWarnings("unchecked")
            Map<String, Boolean> annotationPreconditions =
                    (Map<String, Boolean>) meta.get("precondition");
            preconditions.putAll(annotationPreconditions);
        }

        double cost = meta.containsKey("cost") ? ((Number) meta.get("cost")).doubleValue() : 1.0;
        double benefit =
                meta.containsKey("benefit") ? ((Number) meta.get("benefit")).doubleValue() : 0.0;

        return new GoapAction(goal.name(), preconditions, effects, cost, benefit, Map.of(), null);
    }

    @Override
    public ResolvedGoalGraph plan(
            String targetGoal, GoalRegistry registry, GoalStateEvaluator state) {
        registry
                .resolve(targetGoal)
                .orElseThrow(
                        () -> new GoalPlanningException(targetGoal, "Unknown goal: " + targetGoal));

        List<GoalDefinition> allGoals = collectTransitiveDependencies(targetGoal, registry, state);

        Map<String, Boolean> initialConditions = new HashMap<>();
        for (GoalDefinition goal : allGoals) {
            initialConditions.put(goal.name(), state.isSatisfied(goal));
        }

        if (initialConditions.getOrDefault(targetGoal, false)) {
            List<ResolvedGoal> resolved = new ArrayList<>();
            List<GoalEdge>     edges    = new ArrayList<>();
            buildGraphFromWalk(targetGoal, registry, state, new LinkedHashSet<>(), resolved, edges);
            return new ResolvedGoalGraph(resolved, edges);
        }

        boolean hasCostMetadata = allGoals.stream().anyMatch(g -> g.metadata().containsKey("cost")
                                                                  || g.metadata().containsKey("effect") || g.metadata().containsKey("benefit")
                                                                  || g.metadata().containsKey("precondition"));

        if (!hasCostMetadata) {
            List<ResolvedGoal> resolved = new ArrayList<>();
            List<GoalEdge>     edges    = new ArrayList<>();
            buildGraphFromWalk(targetGoal, registry, state, new LinkedHashSet<>(), resolved, edges);
            return new ResolvedGoalGraph(resolved, edges);
        }

        GoapWorldState   initial        = GoapWorldState.closedWorld(initialConditions);
        Set<String>      goalConditions = Set.of(targetGoal);
        List<GoapAction> actions        = allGoals.stream().map(this::toGoapActionWithBias).toList();

        GoapPlanner goapPlanner = new GoapPlanner();
        List<GoapAction> plan =
                goapPlanner.plan(initial, goalConditions, actions, PlannerConfig.defaults());

        if (plan.isEmpty()) {
            List<ResolvedGoal> resolved = new ArrayList<>();
            List<GoalEdge>     edges    = new ArrayList<>();
            buildGraphFromWalk(targetGoal, registry, state, new LinkedHashSet<>(), resolved, edges);
            return new ResolvedGoalGraph(resolved, edges);
        }

        List<ResolvedGoal> resolved = new ArrayList<>();
        List<GoalEdge>     edges    = new ArrayList<>();

        Set<String> plannedNames = new HashSet<>();
        for (GoapAction action : plan) {
            plannedNames.add(action.name());
        }
        for (GoalDefinition goal : allGoals) {
            if (!plannedNames.contains(goal.name())) {
                resolved.add(new ResolvedGoal(goal, state.isSatisfied(goal)));
            }
        }

        String previousGoal = null;
        for (GoapAction action : plan) {
            GoalDefinition goal = registry.resolve(action.name()).orElse(null);
            if (goal != null) {
                resolved.add(new ResolvedGoal(goal, false));
                if (previousGoal != null) {
                    GoalRequirement matchingReq = findMatchingRequirement(goal, previousGoal, registry);
                    edges.add(new GoalEdge(previousGoal, action.name(), matchingReq));
                }
                previousGoal = action.name();
            }
        }

        GoalDefinition target = registry.resolve(targetGoal).orElseThrow();
        if (resolved.stream().noneMatch(g -> g.name().equals(targetGoal))) {
            resolved.add(new ResolvedGoal(target, state.isSatisfied(target)));
        }

        return new ResolvedGoalGraph(resolved, edges);
    }

    private void buildGraphFromWalk(String goalName, GoalRegistry registry, GoalStateEvaluator state,
                                    Set<String> visited, List<ResolvedGoal> resolved,
                                    List<GoalEdge> edges) {
        if (resolved.stream().anyMatch(g -> g.name().equals(goalName))) {
            return;
        }
        GoalDefinition goal = registry.resolve(goalName)
                                      .orElseThrow(() -> new GoalPlanningException(goalName, "Unknown goal: " + goalName));
        if (visited.contains(goalName)) {
            throw new GoalPlanningException(goalName,
                                            "Circular dependency detected: " + String.join(" -> ", visited) + " -> " + goalName);
        }
        visited.add(goalName);

        for (GoalRequirement req : goal.requires()) {
            switch (req) {
                case GoalRequirement.Named named -> {
                    edges.add(new GoalEdge(named.goalName(), goalName, named));
                    buildGraphFromWalk(named.goalName(), registry, state, visited, resolved, edges);
                }
                case GoalRequirement.Capability cap -> {
                    GoalDefinition provider = resolveCapability(cap, registry, state);
                    if (provider != null) {
                        edges.add(new GoalEdge(provider.name(), goalName, cap));
                        buildGraphFromWalk(provider.name(), registry, state, visited, resolved, edges);
                    }
                }
                case GoalRequirement.Resource ignored -> {}
            }
        }
        resolved.add(new ResolvedGoal(goal, state.isSatisfied(goal)));
        visited.remove(goalName);
    }

    private GoalRequirement findMatchingRequirement(GoalDefinition goal, String previousGoal,
                                                     GoalRegistry registry) {
        for (GoalRequirement req : goal.requires()) {
            switch (req) {
                case GoalRequirement.Named named -> {
                    if (named.goalName().equals(previousGoal)) return named;
                }
                case GoalRequirement.Capability cap -> {
                    GoalDefinition provider = resolveCapability(cap, registry, g -> false);
                    if (provider != null && provider.name().equals(previousGoal)) return cap;
                }
                case GoalRequirement.Resource ignored -> {}
            }
        }
        return GoalRequirement.named(previousGoal);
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
        if (resolutionStore != null) {
            for (GoalDefinition provider : providers) {
                if (resolutionStore.resolve(provider.name()).isPresent()) {
                    return provider;
                }
            }
        }
        for (GoalDefinition provider : providers) {
            if (state.isSatisfied(provider)) {
                return provider;
            }
        }
        return providers.getFirst();
    }

    private List<GoalDefinition> collectTransitiveDependencies(
            String goalName, GoalRegistry registry, GoalStateEvaluator state) {
        List<GoalDefinition> result  = new ArrayList<>();
        Set<String>          visited = new LinkedHashSet<>();
        collectDeps(goalName, registry, state, visited, result);
        return result;
    }

    private void collectDeps(
            String goalName, GoalRegistry registry, GoalStateEvaluator state,
            Set<String> visited, List<GoalDefinition> result) {
        if (visited.contains(goalName)) {return;}
        visited.add(goalName);
        GoalDefinition goal =
                registry
                        .resolve(goalName)
                        .orElseThrow(() -> new GoalPlanningException(goalName, "Unknown goal: " + goalName));
        for (GoalRequirement req : goal.requires()) {
            switch (req) {
                case GoalRequirement.Named named -> collectDeps(named.goalName(), registry, state, visited, result);
                case GoalRequirement.Capability cap -> {
                    GoalDefinition provider = resolveCapability(cap, registry, state);
                    if (provider != null) {
                        collectDeps(provider.name(), registry, state, visited, result);
                    }
                }
                case GoalRequirement.Resource ignored -> {}
            }
        }
        result.add(goal);
    }

    private GoapAction toGoapActionWithBias(GoalDefinition goal) {
        GoapAction action = toGoapAction(goal);
        if (resolutionStore != null && resolutionStore.resolve(goal.name()).isPresent()) {
            double biasedCost = Math.max(0.1, action.cost() * 0.1);
            return new GoapAction(action.name(), action.preconditions(), action.effects(),
                                  biasedCost, action.benefit(), action.softPreconditions(), action.costFunction());
        }
        return action;
    }
}
