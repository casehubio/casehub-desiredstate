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
package io.casehub.desiredstate.goal.engine;

import io.casehub.desiredstate.goal.GoalDefinition;
import io.casehub.desiredstate.goal.GoalPlanner;
import io.casehub.desiredstate.goal.GoalPlanningException;
import io.casehub.desiredstate.goal.GoalRegistry;
import io.casehub.desiredstate.goal.GoalRequirement;
import io.casehub.desiredstate.goal.GoalStateEvaluator;
import io.casehub.desiredstate.goal.ResolvedGoal;
import io.casehub.desiredstate.goal.ResolvedGoalGraph;
import io.casehub.desiredstate.goal.resolver.BackwardChainingGoalPlanner;
import io.casehub.engine.plan.goap.GoapAction;
import io.casehub.engine.plan.goap.GoapPlanner;
import io.casehub.engine.plan.goap.GoapWorldState;
import io.casehub.engine.plan.goap.PlannerConfig;
import jakarta.enterprise.context.ApplicationScoped;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

@ApplicationScoped
public class EngineGoalPlanner implements GoalPlanner {

  private final BackwardChainingGoalPlanner fallback = new BackwardChainingGoalPlanner();

  @Override
  public ResolvedGoalGraph plan(
      String targetGoal, GoalRegistry registry, GoalStateEvaluator state) {
    GoalDefinition target =
        registry
            .resolve(targetGoal)
            .orElseThrow(
                () -> new GoalPlanningException(targetGoal, "Unknown goal: " + targetGoal));

    if (!hasGoapAnnotations(target, registry)) {
      return fallback.plan(targetGoal, registry, state);
    }

    List<GoalDefinition> allGoals = collectTransitiveDependencies(targetGoal, registry);
    List<GoalDefinition> goapGoals =
        allGoals.stream().filter(EngineGoalPlanner::hasGoapMetadata).toList();
    List<GoalDefinition> simpleGoals = allGoals.stream().filter(g -> !hasGoapMetadata(g)).toList();

    Map<String, Boolean> initialConditions = new HashMap<>();
    for (GoalDefinition goal : allGoals) {
      initialConditions.put(goal.name(), state.isSatisfied(goal));
    }
    GoapWorldState initial = GoapWorldState.closedWorld(initialConditions);

    Set<String> goalConditions = Set.of(targetGoal);

    List<GoapAction> actions = goapGoals.stream().map(EngineGoalPlanner::toGoapAction).toList();

    GoapPlanner goapPlanner = new GoapPlanner();
    List<GoapAction> plan =
        goapPlanner.plan(initial, goalConditions, actions, PlannerConfig.defaults());

    List<ResolvedGoal> resolved = new ArrayList<>();
    Map<String, Set<String>> dependencies = new HashMap<>();

    for (GoalDefinition simple : simpleGoals) {
      resolved.add(new ResolvedGoal(simple, state.isSatisfied(simple)));
    }

    String previousGoal = null;
    for (GoapAction action : plan) {
      GoalDefinition goal = registry.resolve(action.name()).orElse(null);
      if (goal != null) {
        resolved.add(new ResolvedGoal(goal, false));
        if (previousGoal != null) {
          dependencies.computeIfAbsent(action.name(), k -> new HashSet<>()).add(previousGoal);
        }
        previousGoal = action.name();
      }
    }

    GoalDefinition targetDef = registry.resolve(targetGoal).orElseThrow();
    if (resolved.stream().noneMatch(g -> g.name().equals(targetGoal))) {
      resolved.add(new ResolvedGoal(targetDef, state.isSatisfied(targetDef)));
    }

    return new ResolvedGoalGraph(resolved, dependencies);
  }

  private boolean hasGoapAnnotations(GoalDefinition goal, GoalRegistry registry) {
    if (hasGoapMetadata(goal)) return true;
    for (GoalRequirement req : goal.requires()) {
      if (req instanceof GoalRequirement.Named named) {
        GoalDefinition dep = registry.resolve(named.goalName()).orElse(null);
        if (dep != null && hasGoapMetadata(dep)) return true;
      }
    }
    return false;
  }

  static boolean hasGoapMetadata(GoalDefinition goal) {
    Map<String, Object> meta = goal.metadata();
    return meta.containsKey("effect")
        || meta.containsKey("cost")
        || meta.containsKey("benefit")
        || meta.containsKey("precondition");
  }

  static GoapAction toGoapAction(GoalDefinition goal) {
    Map<String, Object> meta = goal.metadata();

    @SuppressWarnings("unchecked")
    Map<String, Boolean> effects =
        meta.containsKey("effect")
            ? (Map<String, Boolean>) meta.get("effect")
            : Map.of(goal.name(), true);

    @SuppressWarnings("unchecked")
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

  private List<GoalDefinition> collectTransitiveDependencies(
      String goalName, GoalRegistry registry) {
    List<GoalDefinition> result = new ArrayList<>();
    Set<String> visited = new LinkedHashSet<>();
    collectDeps(goalName, registry, visited, result);
    return result;
  }

  private void collectDeps(
      String goalName, GoalRegistry registry, Set<String> visited, List<GoalDefinition> result) {
    if (visited.contains(goalName)) return;
    visited.add(goalName);
    GoalDefinition goal =
        registry
            .resolve(goalName)
            .orElseThrow(() -> new GoalPlanningException(goalName, "Unknown goal: " + goalName));
    for (GoalRequirement req : goal.requires()) {
      if (req instanceof GoalRequirement.Named named) {
        collectDeps(named.goalName(), registry, visited, result);
      }
    }
    result.add(goal);
  }
}
