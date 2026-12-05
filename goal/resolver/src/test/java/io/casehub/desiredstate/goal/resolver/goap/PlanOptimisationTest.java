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
 * Theme: Plan Optimisation — Pruning and Simulation
 *
 * <p>Domain: Travel planning — getting from A to B with different transport
 * options (taxi, bus, walk), luggage conditions, and route optimisations.</p>
 *
 * <p>Concepts covered:</p>
 * <ul>
 *   <li>Backward pruning: eliminate actions whose effects can't contribute to the goal</li>
 *   <li>Forward simulation: strip actions whose effects are already satisfied</li>
 *   <li>Soft preconditions: preferred conditions that add cost penalty when unmet</li>
 *   <li>Dynamic cost: action cost that varies with world state</li>
 * </ul>
 *
 * <p>Reading order: BackwardPruning → ForwardSimulation → SoftPreconditions → DynamicCost</p>
 */
class PlanOptimisationTest {

  private final GoapPlanner planner = new GoapPlanner();

  @Nested
  class BackwardPruning {

    @Test
    void backward_pruning_excludes_actions_irrelevant_to_goal() {
      var bookTaxi =
          new GoapAction("book-taxi", Map.of(), Map.of("at-destination", true), 0.5);
      var bookHotel =
          new GoapAction("book-hotel", Map.of(), Map.of("hotel-reserved", true), 0.1);
      var initial = GoapWorldState.closedWorld(Map.of());
      var config = new PlannerConfig(10_000, Set.of(), true, false);

      var plan =
          planner.plan(
              initial, Set.of("at-destination"), List.of(bookTaxi, bookHotel), config);

      assertThat(plan)
          .as("Backward pruning traces from goals backward through effects"
              + " — 'book-hotel' produces 'hotel-reserved' which no goal needs,"
              + " so it's excluded from the search space entirely")
          .hasSize(1);
      assertThat(plan.get(0).name()).isEqualTo("book-taxi");
    }

    @Test
    void backward_pruning_keeps_actions_needed_transitively() {
      var walkToStation =
          new GoapAction("walk-to-station", Map.of(), Map.of("at-station", true), 0.5);
      var takeExpress =
          new GoapAction(
              "take-express",
              Map.of("at-station", true),
              Map.of("at-destination", true),
              0.5);
      var buySouvenirs =
          new GoapAction("buy-souvenirs", Map.of(), Map.of("has-souvenirs", true), 0.1);
      var initial = GoapWorldState.closedWorld(Map.of("at-station", false));
      var config = new PlannerConfig(10_000, Set.of(), true, false);

      var plan =
          planner.plan(
              initial,
              Set.of("at-destination"),
              List.of(walkToStation, takeExpress, buySouvenirs),
              config);

      assertThat(plan)
          .extracting(GoapAction::name)
          .as("'walk-to-station' doesn't directly satisfy the goal, but it satisfies"
              + " the precondition of 'take-express' which does — backward pruning"
              + " traces this transitive dependency and keeps both")
          .containsExactly("walk-to-station", "take-express");
    }
  }

  @Nested
  class ForwardSimulation {

    @Test
    void forward_simulation_strips_actions_whose_effects_are_already_satisfied() {
      var walkToStation =
          new GoapAction("walk-to-station", Map.of(), Map.of("at-station", true), 0.5);
      var shuttleToStation =
          new GoapAction(
              "shuttle-to-station",
              Map.of(),
              Map.of("at-station", true, "luggage-checked", true),
              0.6);
      var boardTrain =
          new GoapAction(
              "board-train",
              Map.of("at-station", true, "luggage-checked", true),
              Map.of("at-destination", true),
              0.3);
      var initial =
          GoapWorldState.closedWorld(Map.of("at-station", false, "luggage-checked", false));
      var config = new PlannerConfig(10_000, Set.of(), false, true);

      var plan =
          planner.plan(
              initial,
              Set.of("at-destination"),
              List.of(walkToStation, shuttleToStation, boardTrain),
              config);

      assertThat(plan)
          .extracting(GoapAction::name)
          .as("A* may include 'walk-to-station' because it's cheap, but forward simulation"
              + " replays the plan from the initial state — 'shuttle-to-station' already"
              + " provides 'at-station', so 'walk-to-station' is redundant and stripped")
          .doesNotContain("walk-to-station");
    }
  }

  @Nested
  class SoftPreconditions {

    @Test
    void unsatisfied_soft_precondition_adds_cost_penalty_making_alternative_cheaper() {
      var driveWithGps =
          new GoapAction(
              "drive-with-gps",
              Map.of(),
              Map.of("at-destination", true),
              0.5,
              0.0,
              Map.of("gps-available", true));
      var driveFromMemory =
          new GoapAction(
              "drive-from-memory",
              Map.of(),
              Map.of("at-destination", true),
              0.5,
              0.0,
              Map.of());
      var initial = GoapWorldState.closedWorld(Map.of());

      List<GoapAction> plan =
          planner.plan(
              initial, Set.of("at-destination"), List.of(driveWithGps, driveFromMemory));

      assertThat(plan)
          .extracting(GoapAction::name)
          .as("Both actions have the same base cost (0.5), but 'drive-with-gps' has an"
              + " unsatisfied soft precondition 'gps-available' — this adds a penalty,"
              + " making 'drive-from-memory' cheaper overall")
          .containsExactly("drive-from-memory");
    }
  }

  @Nested
  class DynamicCost {

    @Test
    void dynamic_cost_function_influences_action_selection_based_on_current_state() {
      CostFunction rushHourPricing =
          state -> state.get("rush-hour") == Condition.TRUE ? 100.0 : 1.0;
      var taxi =
          new GoapAction(
              "take-taxi",
              Map.of(),
              Map.of("at-destination", true),
              1.0,
              0.0,
              Map.of(),
              rushHourPricing);
      var bus =
          new GoapAction("take-bus", Map.of(), Map.of("at-destination", true), 5.0);
      var initial = GoapWorldState.closedWorld(Map.of("rush-hour", false));

      var plan =
          planner.plan(
              initial, Set.of("at-destination"), List.of(taxi, bus), PlannerConfig.defaults());

      assertThat(plan.get(0).name())
          .as("Outside rush hour, taxi costs 1.0 vs bus at 5.0 — taxi wins."
              + " During rush hour the cost function would return 100.0, making bus cheaper")
          .isEqualTo("take-taxi");
    }
  }
}
