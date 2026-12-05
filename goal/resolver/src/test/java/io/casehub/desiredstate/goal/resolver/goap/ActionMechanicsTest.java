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
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * Theme: Actions, Preconditions, and Effects
 *
 * <p>Domain: Kitchen cooking — each action is a cooking step with
 * prerequisites (preconditions), outcomes (effects), and varying
 * effort (cost) with optional satisfaction (benefit).</p>
 *
 * <p>Concepts covered:</p>
 * <ul>
 *   <li>Hard preconditions: must be TRUE before the action can execute</li>
 *   <li>Soft preconditions: preferred but not required — add a cost penalty</li>
 *   <li>Effects: what changes in the world after the action executes</li>
 *   <li>Cost and benefit: how the planner weighs alternatives</li>
 *   <li>Dynamic cost functions: cost that depends on current world state</li>
 *   <li>Open world: UNKNOWN satisfies hard preconditions (we don't know it's false)</li>
 * </ul>
 *
 * <p>Reading order: CostAndBenefit → Preconditions → DynamicCost → Validation</p>
 */
class ActionMechanicsTest {

  @Nested
  class CostAndBenefit {

    @Test
    void action_cost_unchanged_when_no_benefit_offset() {
      var boilWater =
          new GoapAction(
              "boil-water", Map.of(), Map.of("water-boiled", true), 0.5, 0.0, Map.of());

      assertThat(boilWater.effectiveCost())
          .as("effectiveCost = cost * (1 - benefit). With benefit=0, effective cost equals raw cost")
          .isEqualTo(0.5);
    }

    @Test
    void benefit_reduces_effective_cost_proportionally() {
      var reuseLeftovers =
          new GoapAction(
              "reuse-leftovers", Map.of(), Map.of("meal-prepared", true), 0.8, 0.5, Map.of());

      assertThat(reuseLeftovers.effectiveCost())
          .as("effectiveCost = 0.8 * (1 - 0.5) = 0.4 — benefit halves the cost")
          .isEqualTo(0.4);
    }

    @Test
    void full_benefit_makes_action_free() {
      var eatFruit =
          new GoapAction(
              "eat-fruit", Map.of(), Map.of("snack-ready", true), 0.8, 1.0, Map.of());

      assertThat(eatFruit.effectiveCost())
          .as("effectiveCost = 0.8 * (1 - 1.0) = 0.0 — maximum benefit offsets all cost")
          .isEqualTo(0.0);
    }

    @Test
    void zero_cost_action_stays_free_regardless_of_benefit() {
      var grabSalt =
          new GoapAction(
              "grab-salt", Map.of(), Map.of("salt-added", true), 0.0, 0.0, Map.of());

      assertThat(grabSalt.effectiveCost())
          .as("Zero cost action is always free — no cost to offset")
          .isEqualTo(0.0);
    }

    @Test
    void cost_above_one_represents_expensive_operations() {
      var slowRoast =
          new GoapAction("slow-roast", Map.of(), Map.of(), 5.0, 0.0, Map.of(), null);

      assertThat(slowRoast.cost())
          .as("Cost is not normalised to [0,1] — values above 1.0 represent expensive actions")
          .isEqualTo(5.0);
      assertThat(slowRoast.effectiveCost()).isEqualTo(5.0);
    }
  }

  @Nested
  class Preconditions {

    @Test
    void hard_preconditions_must_be_met_before_action_can_execute() {
      var brewTea =
          new GoapAction(
              "brew-tea",
              Map.of("water-boiled", true),
              Map.of("tea-brewed", true),
              0.5,
              0.0,
              Map.of());
      var coldKitchen = GoapWorldState.closedWorld(Map.of("water-boiled", false));

      assertThat(brewTea.isApplicable(coldKitchen))
          .as("Cannot brew tea without boiled water"
              + " — hard precondition 'water-boiled' is FALSE")
          .isFalse();
    }

    @Test
    void soft_preconditions_do_not_block_action_applicability() {
      var cookDinner =
          new GoapAction(
              "cook-dinner",
              Map.of("ingredients-ready", true),
              Map.of("dinner-cooked", true),
              0.5,
              0.0,
              Map.of("music-playing", true));
      var kitchen = GoapWorldState.closedWorld(Map.of("ingredients-ready", true));

      assertThat(cookDinner.isApplicable(kitchen))
          .as("Soft precondition 'music-playing' is not met, but the action is still applicable"
              + " — soft preconditions only add a cost penalty in the planner,"
              + " they never block execution")
          .isTrue();
    }

    @Test
    void unknown_state_satisfies_hard_precondition_via_open_world_assumption() {
      var brewTea =
          new GoapAction(
              "brew-tea", Map.of("water-boiled", true), Map.of("tea-brewed", true), 1.0);
      var openWorld = new GoapWorldState(Map.of());

      assertThat(brewTea.isApplicable(openWorld))
          .as("In an open world, UNKNOWN is treated as potentially TRUE"
              + " — the planner explores the possibility rather than ruling it out")
          .isTrue();
    }
  }

  @Nested
  class DynamicCost {

    @Test
    void dynamic_cost_function_adjusts_cost_based_on_world_state() {
      CostFunction partyScaling =
          state -> state.get("large-party") == Condition.TRUE ? 10.0 : 1.0;
      var caterMeal =
          new GoapAction(
              "cater-meal", Map.of(), Map.of(), 1.0, 0.0, Map.of(), partyScaling);

      var smallGathering = GoapWorldState.closedWorld(Map.of("large-party", false));
      assertThat(caterMeal.effectiveCost(smallGathering))
          .as("Small gathering: cost function returns 1.0")
          .isEqualTo(1.0);

      var bigParty = GoapWorldState.closedWorld(Map.of("large-party", true));
      assertThat(caterMeal.effectiveCost(bigParty))
          .as("Large party: cost function returns 10.0"
              + " — same action, different effort depending on context")
          .isEqualTo(10.0);
    }

    @Test
    void static_cost_used_when_no_dynamic_cost_function_provided() {
      var simpleAction =
          new GoapAction("chop-onions", Map.of(), Map.of(), 3.0, 0.0, Map.of(), null);
      var kitchen = GoapWorldState.closedWorld(Map.of());

      assertThat(simpleAction.effectiveCost(kitchen))
          .as("Without a cost function, effectiveCost(state) falls back"
              + " to the static cost * (1 - benefit)")
          .isEqualTo(3.0);
    }
  }

  @Nested
  class Validation {

    @Test
    void negative_cost_is_rejected() {
      assertThatThrownBy(
              () -> new GoapAction("impossible", Map.of(), Map.of(), -1.0, 0.0, Map.of(), null))
          .as("Negative cost would break A* search — cost must be >= 0")
          .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void simple_constructor_defaults_benefit_and_soft_preconditions() {
      var simple = new GoapAction("boil-water", Map.of(), Map.of("water-boiled", true), 0.5);

      assertThat(simple.benefit())
          .as("4-arg constructor defaults benefit to 0.0")
          .isEqualTo(0.0);
      assertThat(simple.softPreconditions())
          .as("4-arg constructor defaults soft preconditions to empty")
          .isEmpty();
      assertThat(simple.effectiveCost()).isEqualTo(0.5);
    }

    @Test
    void six_arg_constructor_defaults_cost_function_to_null() {
      var action =
          new GoapAction(
              "chop-vegetables",
              Map.of(),
              Map.of("vegetables-chopped", true),
              0.5,
              0.0,
              Map.of());

      assertThat(action.costFunction())
          .as("6-arg constructor omits the cost function — static cost only")
          .isNull();
      assertThat(action.effectiveCost()).isEqualTo(0.5);
    }
  }
}
