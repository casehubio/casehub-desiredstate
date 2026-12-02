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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.casehub.desiredstate.goal.GoalDefinition;
import io.casehub.desiredstate.goal.GoalPlanningException;
import io.casehub.desiredstate.goal.GoalRequirement;
import io.casehub.desiredstate.goal.InMemoryGoalRegistry;
import io.casehub.desiredstate.goal.ResolvedGoal;
import io.casehub.desiredstate.goal.ResolvedGoalGraph;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class EngineGoalPlannerTest {

  private final EngineGoalPlanner planner = new EngineGoalPlanner();

  @Test
  void readsEffectCostBenefitFromMetadata() {
    var registry = new InMemoryGoalRegistry();
    registry.register(
        GoalDefinition.builder("install-db")
            .metadata(
                Map.of(
                    "effect", Map.of("install-db", true, "database-available", true),
                    "cost", 5.0,
                    "benefit", 0.2))
            .build());

    ResolvedGoalGraph graph = planner.plan("install-db", registry, goal -> false);

    assertThat(graph.goals()).isNotEmpty();
    assertThat(graph.goals().stream().anyMatch(g -> g.name().equals("install-db"))).isTrue();
  }

  @Test
  void optimalSequenceWhenCostsDiffer() {
    var registry = new InMemoryGoalRegistry();
    registry.register(
        GoalDefinition.builder("target")
            .requires(List.of(GoalRequirement.named("dep-a"), GoalRequirement.named("dep-b")))
            .metadata(Map.of("effect", Map.of("target", true), "cost", 1.0))
            .build());
    registry.register(
        GoalDefinition.builder("dep-a")
            .metadata(Map.of("effect", Map.of("dep-a", true), "cost", 10.0))
            .build());
    registry.register(
        GoalDefinition.builder("dep-b")
            .metadata(Map.of("effect", Map.of("dep-b", true), "cost", 2.0))
            .build());

    ResolvedGoalGraph graph = planner.plan("target", registry, goal -> false);

    assertThat(graph.goals()).isNotEmpty();
    List<String> names = graph.goals().stream().map(ResolvedGoal::name).toList();
    assertThat(names).contains("dep-a", "dep-b", "target");
  }

  @Test
  void fallsBackToBackwardChainingWithoutGoapAnnotations() {
    var registry = new InMemoryGoalRegistry();
    registry.register(
        GoalDefinition.builder("simple-goal")
            .requires(List.of(GoalRequirement.named("simple-dep")))
            .build());
    registry.register(GoalDefinition.builder("simple-dep").build());

    ResolvedGoalGraph graph = planner.plan("simple-goal", registry, goal -> false);

    assertThat(graph.goals()).hasSize(2);
    assertThat(graph.goals().get(0).name()).isEqualTo("simple-dep");
    assertThat(graph.goals().get(1).name()).isEqualTo("simple-goal");
  }

  @Test
  void mixedModeGoapsAndSimpleGoals() {
    var registry = new InMemoryGoalRegistry();
    registry.register(
        GoalDefinition.builder("goap-goal")
            .requires(List.of(GoalRequirement.named("simple-prereq")))
            .metadata(Map.of("effect", Map.of("goap-goal", true), "cost", 3.0))
            .build());
    registry.register(GoalDefinition.builder("simple-prereq").build());

    ResolvedGoalGraph graph = planner.plan("goap-goal", registry, goal -> false);

    assertThat(graph.goals()).isNotEmpty();
    List<String> names = graph.goals().stream().map(ResolvedGoal::name).toList();
    assertThat(names).contains("simple-prereq", "goap-goal");
  }

  @Test
  void alreadySatisfiedGoalSkipsPlanning() {
    var registry = new InMemoryGoalRegistry();
    registry.register(
        GoalDefinition.builder("satisfied")
            .metadata(Map.of("effect", Map.of("satisfied", true), "cost", 1.0))
            .build());

    ResolvedGoalGraph graph = planner.plan("satisfied", registry, goal -> true);

    assertThat(graph.goals()).hasSize(1);
    assertThat(graph.goals().getFirst().alreadySatisfied()).isTrue();
  }

  @Test
  void costAwareCapabilityResolution() {
    var registry = new InMemoryGoalRegistry();
    registry.register(
        GoalDefinition.builder("need-storage")
            .requires(List.of(GoalRequirement.named("storage-provider")))
            .metadata(Map.of("effect", Map.of("need-storage", true), "cost", 1.0))
            .build());
    registry.register(
        GoalDefinition.builder("storage-provider")
            .metadata(Map.of("effect", Map.of("storage-provider", true), "cost", 5.0))
            .build());

    ResolvedGoalGraph graph = planner.plan("need-storage", registry, goal -> false);

    assertThat(graph.goals()).isNotEmpty();
  }

  @Test
  void unknownGoalThrows() {
    var registry = new InMemoryGoalRegistry();

    assertThatThrownBy(() -> planner.plan("missing", registry, goal -> false))
        .isInstanceOf(GoalPlanningException.class)
        .hasMessageContaining("Unknown goal");
  }

  @Test
  void hasGoapMetadataDetectsAnnotations() {
    GoalDefinition withEffect =
        GoalDefinition.builder("g").metadata(Map.of("effect", Map.of("done", true))).build();
    GoalDefinition withCost = GoalDefinition.builder("g2").metadata(Map.of("cost", 5.0)).build();
    GoalDefinition withBenefit =
        GoalDefinition.builder("g3").metadata(Map.of("benefit", 0.5)).build();
    GoalDefinition without = GoalDefinition.builder("g4").build();

    assertThat(EngineGoalPlanner.hasGoapMetadata(withEffect)).isTrue();
    assertThat(EngineGoalPlanner.hasGoapMetadata(withCost)).isTrue();
    assertThat(EngineGoalPlanner.hasGoapMetadata(withBenefit)).isTrue();
    assertThat(EngineGoalPlanner.hasGoapMetadata(without)).isFalse();
  }

  @Test
  void toGoapActionMapsFieldsCorrectly() {
    GoalDefinition goal =
        GoalDefinition.builder("install")
            .requires(List.of(GoalRequirement.named("prereq")))
            .metadata(
                Map.of(
                    "effect", Map.of("install", true, "tool-available", true),
                    "cost", 3.5,
                    "benefit", 0.1))
            .build();

    var action = EngineGoalPlanner.toGoapAction(goal);

    assertThat(action.name()).isEqualTo("install");
    assertThat(action.effects())
        .containsEntry("install", true)
        .containsEntry("tool-available", true);
    assertThat(action.preconditions()).containsEntry("prereq", true);
    assertThat(action.cost()).isEqualTo(3.5);
    assertThat(action.benefit()).isEqualTo(0.1);
  }

  @Test
  void hasGoapMetadataDetectsPrecondition() {
    GoalDefinition withPrecondition =
        GoalDefinition.builder("g")
            .metadata(Map.of("precondition", Map.of("database", false)))
            .build();
    assertThat(EngineGoalPlanner.hasGoapMetadata(withPrecondition)).isTrue();
  }

  @Test
  void preconditionFromMetadataMergedIntoPreconditions() {
    GoalDefinition goal =
        GoalDefinition.builder("install-db")
            .requires(List.of(GoalRequirement.named("prereq")))
            .metadata(
                Map.of(
                    "precondition", Map.of("database", false),
                    "effect", Map.of("database", true),
                    "cost", 5.0))
            .build();

    var action = EngineGoalPlanner.toGoapAction(goal);

    assertThat(action.preconditions()).containsEntry("prereq", true);
    assertThat(action.preconditions()).containsEntry("database", false);
    assertThat(action.effects()).containsEntry("database", true);
    assertThat(action.cost()).isEqualTo(5.0);
  }
}
