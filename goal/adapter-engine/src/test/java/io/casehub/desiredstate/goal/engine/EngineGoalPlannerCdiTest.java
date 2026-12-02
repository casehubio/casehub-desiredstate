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

import io.casehub.desiredstate.goal.GoalDefinition;
import io.casehub.desiredstate.goal.GoalPlanner;
import io.casehub.desiredstate.goal.GoalRequirement;
import io.casehub.desiredstate.goal.InMemoryGoalRegistry;
import io.casehub.desiredstate.goal.ResolvedGoalGraph;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

@QuarkusTest
class EngineGoalPlannerCdiTest {

  @Inject GoalPlanner goalPlanner;

  @Test
  void engineGoalPlannerDisplacesDefaultBean() {
    assertThat(goalPlanner).isInstanceOf(EngineGoalPlanner.class);
  }

  @Test
  void fallbackToBackwardChainingWithinCdiContext() {
    var registry = new InMemoryGoalRegistry();
    registry.register(
        GoalDefinition.builder("simple-goal")
            .requires(List.of(GoalRequirement.named("simple-dep")))
            .build());
    registry.register(GoalDefinition.builder("simple-dep").build());

    ResolvedGoalGraph graph = goalPlanner.plan("simple-goal", registry, goal -> false);

    assertThat(graph.goals()).hasSize(2);
    assertThat(graph.goals().get(0).name()).isEqualTo("simple-dep");
    assertThat(graph.goals().get(1).name()).isEqualTo("simple-goal");
  }

  @Test
  void noGoalRegistryDuplicateNameConflict() {
    var registry = new InMemoryGoalRegistry();
    registry.register(
        GoalDefinition.builder("goal-a")
            .metadata(Map.of("effect", Map.of("goal-a", true), "cost", 1.0))
            .build());
    registry.register(
        GoalDefinition.builder("goal-b")
            .requires(List.of(GoalRequirement.named("goal-a")))
            .metadata(Map.of("effect", Map.of("goal-b", true), "cost", 2.0))
            .build());

    ResolvedGoalGraph graph = goalPlanner.plan("goal-b", registry, goal -> false);

    assertThat(graph.goals()).isNotEmpty();
    assertThat(graph.goals().stream().map(g -> g.name()).toList()).contains("goal-a", "goal-b");
  }
}
