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

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * Theme: Planner Configuration and Safety Limits
 *
 * <p>How to control planner behaviour: iteration ceilings prevent
 * runaway searches, blacklists exclude specific actions, and
 * the two optimisation flags (backward pruning, forward simulation)
 * control the search strategy.</p>
 *
 * <p>Reading order: Defaults → SafetyLimits → ActionBlacklisting</p>
 */
class PlannerConfigurationTest {

  @Nested
  class Defaults {

    @Test
    void default_config_enables_both_optimisations_with_safe_iteration_ceiling() {
      var config = PlannerConfig.defaults();

      assertThat(config.maxIterations())
          .as("10,000 iterations is the safety ceiling"
              + " — prevents infinite loops in complex state spaces")
          .isEqualTo(10_000);
      assertThat(config.blacklistedActions())
          .as("No actions are blacklisted by default")
          .isEmpty();
      assertThat(config.backwardPruning())
          .as("Backward pruning is on by default"
              + " — reduces search space by eliminating irrelevant actions")
          .isTrue();
      assertThat(config.forwardSimulation())
          .as("Forward simulation is on by default"
              + " — strips redundant actions from the final plan")
          .isTrue();
    }
  }

  @Nested
  class SafetyLimits {

    @Test
    void zero_iterations_rejected_as_planner_must_explore_at_least_one_node() {
      assertThatThrownBy(() -> new PlannerConfig(0, Set.of(), true, true))
          .as("maxIterations < 1 is invalid"
              + " — the planner needs at least one iteration to find anything")
          .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void planner_gives_up_when_iteration_ceiling_is_reached() {
      var compile = new GoapAction("compile", Map.of(), Map.of("compiled", true), 0.5);
      var deploy =
          new GoapAction(
              "deploy", Map.of("compiled", true), Map.of("deployed", true), 0.5);
      var initial = GoapWorldState.closedWorld(Map.of("compiled", false));
      var config = new PlannerConfig(1, Set.of(), false, false);

      var plan =
          new GoapPlanner()
              .plan(initial, Set.of("deployed"), List.of(compile, deploy), config);

      assertThat(plan)
          .as("With maxIterations=1, the planner can explore only one node"
              + " — not enough to chain compile→deploy,"
              + " so it returns empty rather than looping forever")
          .isEmpty();
    }

    @Test
    void blacklisted_actions_are_defensively_copied_to_prevent_external_mutation() {
      var mutable = new HashSet<>(Set.of("dangerous-action"));
      var config = new PlannerConfig(100, mutable, true, true);

      mutable.add("another-action");

      assertThat(config.blacklistedActions())
          .as("PlannerConfig defensively copies the set"
              + " — external mutations after construction have no effect")
          .containsExactly("dangerous-action");
    }
  }

  @Nested
  class ActionBlacklisting {

    @Test
    void blacklisted_actions_are_excluded_even_when_they_offer_the_cheapest_path() {
      var fastButDangerous =
          new GoapAction(
              "deploy-to-prod-directly", Map.of(), Map.of("deployed", true), 0.1);
      var safeRoute =
          new GoapAction(
              "deploy-via-staging", Map.of(), Map.of("deployed", true), 0.5);
      var initial = GoapWorldState.closedWorld(Map.of());
      var config =
          new PlannerConfig(10_000, Set.of("deploy-to-prod-directly"), false, false);

      var plan =
          new GoapPlanner()
              .plan(
                  initial,
                  Set.of("deployed"),
                  List.of(fastButDangerous, safeRoute),
                  config);

      assertThat(plan)
          .as("'deploy-to-prod-directly' is cheaper (0.1 vs 0.5) but blacklisted"
              + " — the planner ignores it entirely")
          .hasSize(1);
      assertThat(plan.get(0).name()).isEqualTo("deploy-via-staging");
    }
  }
}
