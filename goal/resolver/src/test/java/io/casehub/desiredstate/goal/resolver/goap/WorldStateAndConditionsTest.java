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

import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * Theme: World State and Ternary Conditions
 *
 * <p>Domain: Kitchen preparation — tracking which ingredients are ready,
 * which steps are complete, and what's unknown until you check.</p>
 *
 * <p>Concepts covered:</p>
 * <ul>
 *   <li>Ternary logic: TRUE, FALSE, UNKNOWN (not just boolean)</li>
 *   <li>Closed world vs open world assumptions</li>
 *   <li>Immutable state transitions via {@code with()}</li>
 *   <li>Goal satisfaction checking</li>
 * </ul>
 *
 * <p>Reading order: TernaryLogic → StateTransitions → GoalSatisfaction</p>
 */
class WorldStateAndConditionsTest {

  @Nested
  class TernaryLogic {

    @Test
    void true_maps_to_TRUE_condition() {
      assertThat(Condition.fromBoolean(true))
          .as("Boolean true converts to the ternary TRUE condition")
          .isEqualTo(Condition.TRUE);
    }

    @Test
    void false_maps_to_FALSE_condition() {
      assertThat(Condition.fromBoolean(false))
          .as("Boolean false converts to the ternary FALSE condition — distinct from UNKNOWN")
          .isEqualTo(Condition.FALSE);
    }

    @Test
    void only_TRUE_satisfies_a_condition_check() {
      var kitchen =
          new GoapWorldState(
              Map.of(
                  "water-boiled", Condition.TRUE,
                  "vegetables-raw", Condition.FALSE,
                  "oven-status", Condition.UNKNOWN));

      assertThat(kitchen.satisfies("water-boiled"))
          .as("TRUE means the condition is definitely met")
          .isTrue();
      assertThat(kitchen.satisfies("vegetables-raw"))
          .as("FALSE means the condition is definitely not met")
          .isFalse();
      assertThat(kitchen.satisfies("oven-status"))
          .as("UNKNOWN means we haven't checked — treated as not satisfied for safety")
          .isFalse();
    }
  }

  @Nested
  class StateTransitions {

    @Test
    void closed_world_maps_booleans_to_ternary_conditions() {
      var kitchen = GoapWorldState.closedWorld(Map.of("water-boiled", true, "pan-heated", false));

      assertThat(kitchen.get("water-boiled"))
          .as("true maps to TRUE in closed world")
          .isEqualTo(Condition.TRUE);
      assertThat(kitchen.get("pan-heated"))
          .as("false maps to FALSE in closed world")
          .isEqualTo(Condition.FALSE);
      assertThat(kitchen.get("oven-preheated"))
          .as("Absent keys are UNKNOWN — closed world only covers declared state")
          .isEqualTo(Condition.UNKNOWN);
    }

    @Test
    void unknown_state_returned_for_unchecked_conditions() {
      var kitchen = new GoapWorldState(Map.of("water-boiled", Condition.TRUE));

      assertThat(kitchen.get("oven-preheated"))
          .as("Conditions not in the state map are UNKNOWN, not FALSE"
              + " — the planner hasn't checked them yet")
          .isEqualTo(Condition.UNKNOWN);
    }

    @Test
    void preparing_an_ingredient_updates_its_condition() {
      var before = new GoapWorldState(Map.of("vegetables-chopped", Condition.FALSE));

      var after = before.with("vegetables-chopped", Condition.TRUE);

      assertThat(after.get("vegetables-chopped"))
          .as("with() produces a new state with the updated condition"
              + " — world state is immutable")
          .isEqualTo(Condition.TRUE);
    }

    @Test
    void boolean_shorthand_converts_to_ternary_condition() {
      var kitchen = new GoapWorldState(Map.of());

      var updated = kitchen.with("water-boiled", true);

      assertThat(updated.get("water-boiled"))
          .as("with(key, boolean) is a convenience that converts to Condition internally")
          .isEqualTo(Condition.TRUE);
    }
  }

  @Nested
  class GoalSatisfaction {

    @Test
    void kitchen_is_ready_when_all_ingredients_are_prepared() {
      var kitchen =
          GoapWorldState.closedWorld(Map.of("water-boiled", true, "vegetables-chopped", true));

      assertThat(kitchen.satisfiesAll(Set.of("water-boiled", "vegetables-chopped")))
          .as("All goal conditions are TRUE — the kitchen is ready for the next step")
          .isTrue();
    }

    @Test
    void kitchen_is_not_ready_when_any_ingredient_is_missing() {
      var kitchen = GoapWorldState.closedWorld(Map.of("water-boiled", true));

      assertThat(kitchen.satisfiesAll(Set.of("water-boiled", "vegetables-chopped")))
          .as("'vegetables-chopped' is UNKNOWN (not in state) — not all goals are satisfied")
          .isFalse();
    }

    @Test
    void empty_goal_set_is_always_satisfied() {
      var kitchen = GoapWorldState.closedWorld(Map.of("water-boiled", true));

      assertThat(kitchen.satisfiesAll(Set.of()))
          .as("No goals to satisfy means trivially satisfied — vacuous truth")
          .isTrue();
    }
  }
}
