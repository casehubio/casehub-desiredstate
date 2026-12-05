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

/**
 * GOAP (Goal-Oriented Action Planning) — A* planner test suite.
 *
 * <h2>Reading order</h2>
 *
 * <ol>
 *   <li>{@link WorldStateAndConditionsTest} — Start here. Ternary logic (TRUE/FALSE/UNKNOWN),
 *       closed vs open worlds, and how the planner tracks what it knows about the world.
 *       <em>Domain: kitchen preparation.</em></li>
 *   <li>{@link ActionMechanicsTest} — How actions work: preconditions gate execution,
 *       effects change state, cost/benefit determine which path the planner prefers.
 *       <em>Domain: kitchen cooking.</em></li>
 *   <li>{@link PlanningFundamentalsTest} — The A* search itself: single-step plans,
 *       dependency chains, compound goals, and cost-based path selection.
 *       <em>Domain: software build pipeline.</em></li>
 *   <li>{@link PlanOptimisationTest} — Making plans better: backward pruning shrinks the
 *       search space, forward simulation strips redundant actions.
 *       <em>Domain: travel planning.</em></li>
 *   <li>{@link PlannerConfigurationTest} — Safety and control: iteration ceilings prevent
 *       runaway searches, blacklists exclude specific actions.
 *       <em>Domain: deployment safety.</em></li>
 * </ol>
 *
 * <p>Each test class uses a relatable domain to make planning concepts concrete. Test methods
 * are named as sentences describing observable behaviour, and assertions include {@code as()}
 * messages explaining what is being verified and why.</p>
 *
 * <p>For goal-level planning (GoalDefinition → resolved plan, capability resolution,
 * cost optimisation), see {@link io.casehub.desiredstate.goal.resolver.GoalResolverTest}
 * in the parent package.</p>
 */
package io.casehub.desiredstate.goal.resolver.goap;
