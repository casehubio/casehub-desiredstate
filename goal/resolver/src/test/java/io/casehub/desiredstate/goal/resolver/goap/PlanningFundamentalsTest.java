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
package io.casehub.desiredstate.goal.resolver.goap;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * Theme: Planning Fundamentals — A* Search
 *
 * <p>Domain: Software build pipeline — compile, test, package, deploy.
 * Dependency chains are intuitive: you can't test before compiling,
 * can't deploy before packaging.</p>
 *
 * <p>Concepts covered:</p>
 * <ul>
 *   <li>Single-step plans: one action bridges initial state to goal</li>
 *   <li>Multi-step chains: actions form a dependency sequence</li>
 *   <li>Compound goals: multiple conditions must be satisfied simultaneously</li>
 *   <li>Cost-based selection: A* prefers lower-cost paths</li>
 *   <li>Unreachable goals: when no action sequence can satisfy the goal</li>
 * </ul>
 *
 * <p>Reading order: SingleStep → Chaining → CompoundGoals → CostSelection → EdgeCases</p>
 */
class PlanningFundamentalsTest {

  private final GoapPlanner planner = new GoapPlanner();

  @Nested
  class SingleStep {

    @Test
    void planner_finds_single_step_plan_when_one_action_reaches_goal() {
      var compile = new GoapAction("compile", Map.of(), Map.of("compiled", true), 0.3);
      var initial = GoapWorldState.closedWorld(Map.of());

      List<GoapAction> plan = planner.plan(initial, "compiled", List.of(compile));

      assertThat(plan)
          .extracting(GoapAction::name)
          .as("One action available, one goal to satisfy — planner picks the only option")
          .containsExactly("compile");
    }
  }

  @Nested
  class Chaining {

    @Test
    void planner_chains_actions_when_goal_requires_multiple_state_transitions() {
      var compile = new GoapAction("compile", Map.of(), Map.of("compiled", true), 0.3);
      var test =
          new GoapAction("test", Map.of("compiled", true), Map.of("tested", true), 0.5);
      var initial = GoapWorldState.closedWorld(Map.of("compiled", false));

      List<GoapAction> plan = planner.plan(initial, Set.of("tested"), List.of(compile, test));

      assertThat(plan)
          .extracting(GoapAction::name)
          .as("'test' requires 'compiled'=true, so the planner chains: compile first, then test")
          .containsExactly("compile", "test");
    }
  }

  @Nested
  class CompoundGoals {

    @Test
    void planner_satisfies_multiple_goals_simultaneously() {
      var compile = new GoapAction("compile", Map.of(), Map.of("compiled", true), 0.3);
      var lint = new GoapAction("lint", Map.of(), Map.of("linted", true), 0.5);
      var initial = GoapWorldState.closedWorld(Map.of());

      List<GoapAction> plan =
          planner.plan(initial, Set.of("compiled", "linted"), List.of(compile, lint));

      assertThat(plan)
          .extracting(GoapAction::name)
          .as("Both goals are independent — planner includes both actions in any order")
          .containsExactlyInAnyOrder("compile", "lint");
    }

    @Test
    void planner_returns_empty_plan_when_all_goals_already_satisfied() {
      var compile = new GoapAction("compile", Map.of(), Map.of("compiled", true), 0.3);
      var initial = GoapWorldState.closedWorld(Map.of("compiled", true, "linted", true));

      List<GoapAction> plan =
          planner.plan(initial, Set.of("compiled", "linted"), List.of(compile));

      assertThat(plan)
          .as("All goals already TRUE in the initial state — nothing to do")
          .isEmpty();
    }
  }

  @Nested
  class CostSelection {

    @Test
    void planner_prefers_cheaper_action_when_multiple_paths_reach_same_goal() {
      var fastBuild =
          new GoapAction(
              "fast-build", Map.of(), Map.of("compiled", true), 0.3, 0.5, Map.of());
      var fullBuild =
          new GoapAction(
              "full-build", Map.of(), Map.of("compiled", true), 0.8, 0.0, Map.of());
      var initial = GoapWorldState.closedWorld(Map.of());

      List<GoapAction> plan =
          planner.plan(initial, Set.of("compiled"), List.of(fastBuild, fullBuild));

      assertThat(plan)
          .extracting(GoapAction::name)
          .as("fast-build: effectiveCost = 0.3 * (1-0.5) = 0.15 vs full-build: 0.8"
              + " — A* picks the cheaper path")
          .containsExactly("fast-build");
    }

    @Test
    void planner_accepts_expensive_actions_when_they_are_the_only_path() {
      var heavyLift = new GoapAction("full-rebuild", Map.of(), Map.of("deployed", true), 50.0);
      var initial = GoapWorldState.closedWorld(Map.of());

      var plan = planner.plan(initial, Set.of("deployed"), List.of(heavyLift), PlannerConfig.defaults());

      assertThat(plan)
          .as("Even with high cost, the planner finds the plan"
              + " — cost influences selection, not feasibility")
          .hasSize(1);
      assertThat(plan.get(0).name()).isEqualTo("full-rebuild");
    }
  }

  @Nested
  class EdgeCases {

    @Test
    void planner_returns_empty_plan_when_no_action_sequence_can_reach_goal() {
      var deploy =
          new GoapAction(
              "deploy", Map.of("packaged", true), Map.of("deployed", true), 0.3);
      var initial = GoapWorldState.closedWorld(Map.of("packaged", false));

      List<GoapAction> plan = planner.plan(initial, Set.of("deployed"), List.of(deploy));

      assertThat(plan)
          .as("'deploy' requires 'packaged'=true, but no action produces it"
              + " — goal is unreachable")
          .isEmpty();
    }
  }
}
