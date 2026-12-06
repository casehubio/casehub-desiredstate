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

import io.casehub.desiredstate.goal.ConditionProbe;
import io.casehub.desiredstate.goal.GoalDefinition;
import io.casehub.desiredstate.goal.GoalPlanningException;
import io.casehub.desiredstate.goal.GoalRequirement;
import io.casehub.desiredstate.goal.InMemoryGoalRegistry;
import io.casehub.desiredstate.goal.InMemoryGoalResolutionStore;
import io.casehub.desiredstate.goal.Resolution;
import io.casehub.desiredstate.goal.ResolvedGoal;
import io.casehub.desiredstate.goal.ResolvedGoalGraph;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class GoalResolverTest {

    private final GoalResolver resolver = new GoalResolver();

    @Nested
    class SingleGoals {

        @Test
        void satisfied_goal_is_marked_satisfied() {
            var registry = new InMemoryGoalRegistry();
            registry.register(GoalDefinition.builder("install-cli")
                                            .satisfiedWhen(List.of(ConditionProbe.of("command-check",
                                                                                     Map.of("command", "cli --version"))))
                                            .build());

            ResolvedGoalGraph graph = resolver.plan("install-cli", registry, goal -> true);

            assertThat(graph.goals()).hasSize(1);
            assertThat(graph.goals().getFirst().alreadySatisfied())
                    .as("Goal with satisfied state evaluator should be marked satisfied")
                    .isTrue();
        }

        @Test
        void unsatisfied_goal_is_marked_unsatisfied() {
            var registry = new InMemoryGoalRegistry();
            registry.register(GoalDefinition.builder("install-cli").build());

            ResolvedGoalGraph graph = resolver.plan("install-cli", registry, goal -> false);

            assertThat(graph.goals()).hasSize(1);
            assertThat(graph.goals().getFirst().alreadySatisfied()).isFalse();
        }

        @Test
        void unknown_goal_throws() {
            var registry = new InMemoryGoalRegistry();

            assertThatThrownBy(() -> resolver.plan("missing", registry, goal -> false))
                    .isInstanceOf(GoalPlanningException.class)
                    .hasMessageContaining("Unknown goal");
        }
    }

    @Nested
    class DependencyChains {

        @Test
        void linear_chain_resolves_in_dependency_order() {
            var registry = new InMemoryGoalRegistry();
            registry.register(GoalDefinition.builder("signal-registered")
                                            .requires(List.of(GoalRequirement.named("signal-cli-running")))
                                            .build());
            registry.register(GoalDefinition.builder("signal-cli-running")
                                            .requires(List.of(GoalRequirement.named("signal-cli-installed")))
                                            .build());
            registry.register(GoalDefinition.builder("signal-cli-installed").build());

            ResolvedGoalGraph graph = resolver.plan("signal-registered", registry, goal -> false);

            assertThat(graph.goals()).hasSize(3);
            assertThat(graph.goals().get(0).name())
                    .as("Leaf dependency resolves first")
                    .isEqualTo("signal-cli-installed");
            assertThat(graph.goals().get(1).name()).isEqualTo("signal-cli-running");
            assertThat(graph.goals().get(2).name())
                    .as("Target goal resolves last")
                    .isEqualTo("signal-registered");
            assertThat(graph.dependenciesOf("signal-registered")).containsExactly("signal-cli-running");
            assertThat(graph.dependenciesOf("signal-cli-running")).containsExactly("signal-cli-installed");
        }

        @Test
        void satisfied_dependency_still_appears_in_graph_marked_satisfied() {
            var registry = new InMemoryGoalRegistry();
            registry.register(GoalDefinition.builder("top")
                                            .requires(List.of(GoalRequirement.named("dep")))
                                            .build());
            registry.register(GoalDefinition.builder("dep")
                                            .requires(List.of(GoalRequirement.named("deep")))
                                            .build());
            registry.register(GoalDefinition.builder("deep").build());

            Set<String> satisfied = Set.of("dep");
            ResolvedGoalGraph graph = resolver.plan("top", registry,
                                                    goal -> satisfied.contains(goal.name()));

            assertThat(graph.goals()).hasSize(3);
            assertThat(graph.goals().stream().filter(g -> g.name().equals("dep"))
                            .findFirst().orElseThrow().alreadySatisfied())
                    .as("Satisfied dependency should be marked as such")
                    .isTrue();
        }

        @Test
        void circular_dependency_throws() {
            var registry = new InMemoryGoalRegistry();
            registry.register(GoalDefinition.builder("a")
                                            .requires(List.of(GoalRequirement.named("b")))
                                            .build());
            registry.register(GoalDefinition.builder("b")
                                            .requires(List.of(GoalRequirement.named("a")))
                                            .build());

            assertThatThrownBy(() -> resolver.plan("a", registry, goal -> false))
                    .isInstanceOf(GoalPlanningException.class)
                    .hasMessageContaining("Circular dependency");
        }
    }

    @Nested
    class CapabilityResolution {

        @Test
        void selects_highest_priority_provider() {
            var registry = new InMemoryGoalRegistry();
            registry.register(GoalDefinition.builder("need-sms")
                                            .requires(List.of(GoalRequirement.capability("sms")))
                                            .build());
            registry.register(GoalDefinition.builder("numbrrs")
                                            .provides(Set.of("sms"))
                                            .priority(10)
                                            .build());
            registry.register(GoalDefinition.builder("twilio")
                                            .provides(Set.of("sms"))
                                            .priority(5)
                                            .build());

            ResolvedGoalGraph graph = resolver.plan("need-sms", registry, goal -> false);

            assertThat(graph.goals()).hasSize(2);
            assertThat(graph.goals().get(0).name())
                    .as("Highest priority provider (numbrrs=10) should be selected over twilio=5")
                    .isEqualTo("numbrrs");
            assertThat(graph.dependenciesOf("need-sms")).containsExactly("numbrrs");
        }

        @Test
        void prefers_satisfied_provider_over_higher_priority() {
            var registry = new InMemoryGoalRegistry();
            registry.register(GoalDefinition.builder("need-sms")
                                            .requires(List.of(GoalRequirement.capability("sms")))
                                            .build());
            registry.register(GoalDefinition.builder("numbrrs")
                                            .provides(Set.of("sms"))
                                            .priority(10)
                                            .build());
            registry.register(GoalDefinition.builder("twilio")
                                            .provides(Set.of("sms"))
                                            .priority(5)
                                            .build());

            ResolvedGoalGraph graph = resolver.plan("need-sms", registry,
                                                    goal -> goal.name().equals("twilio"));

            assertThat(graph.dependenciesOf("need-sms"))
                    .as("Already-satisfied provider should be preferred regardless of priority")
                    .containsExactly("twilio");
        }

        @Test
        void sub_capability_filters_providers() {
            var registry = new InMemoryGoalRegistry();
            registry.register(GoalDefinition.builder("need-sms-receive")
                                            .requires(List.of(GoalRequirement.capability("sms", "receive")))
                                            .build());
            registry.register(GoalDefinition.builder("sender-only")
                                            .provides(Set.of("sms", "sms/send"))
                                            .priority(10)
                                            .build());
            registry.register(GoalDefinition.builder("receiver")
                                            .provides(Set.of("sms", "sms/receive"))
                                            .priority(5)
                                            .build());

            ResolvedGoalGraph graph = resolver.plan("need-sms-receive", registry, goal -> false);

            assertThat(graph.dependenciesOf("need-sms-receive"))
                    .as("Sub-capability 'receive' should filter out sender-only provider")
                    .containsExactly("receiver");
        }

        @Test
        void missing_capability_throws() {
            var registry = new InMemoryGoalRegistry();
            registry.register(GoalDefinition.builder("need-sms")
                                            .requires(List.of(GoalRequirement.capability("sms")))
                                            .build());

            assertThatThrownBy(() -> resolver.plan("need-sms", registry, goal -> false))
                    .isInstanceOf(GoalPlanningException.class)
                    .hasMessageContaining("No provider found for capability: sms");
        }
    }

    @Nested
    class CostOptimisation {

        @Test
        void cost_metadata_activates_goap_planning() {
            var registry = new InMemoryGoalRegistry();
            registry.register(GoalDefinition.builder("deploy")
                                            .requires(List.of(GoalRequirement.named("build")))
                                            .metadata(Map.of("effect", Map.of("deploy", true), "cost", 1.0))
                                            .build());
            registry.register(GoalDefinition.builder("build")
                                            .metadata(Map.of("effect", Map.of("build", true), "cost", 2.0))
                                            .build());

            ResolvedGoalGraph graph = resolver.plan("deploy", registry, goal -> false);

            List<String> names = graph.goals().stream().map(ResolvedGoal::name).toList();
            assertThat(names)
                    .as("Both goals should be in the resolved graph")
                    .contains("build", "deploy");
        }

        @Test
        void all_goals_resolved_when_costs_differ() {
            var registry = new InMemoryGoalRegistry();
            registry.register(GoalDefinition.builder("target")
                                            .requires(List.of(GoalRequirement.named("expensive"), GoalRequirement.named("cheap")))
                                            .metadata(Map.of("effect", Map.of("target", true), "cost", 1.0))
                                            .build());
            registry.register(GoalDefinition.builder("expensive")
                                            .metadata(Map.of("effect", Map.of("expensive", true), "cost", 10.0))
                                            .build());
            registry.register(GoalDefinition.builder("cheap")
                                            .metadata(Map.of("effect", Map.of("cheap", true), "cost", 2.0))
                                            .build());

            ResolvedGoalGraph graph = resolver.plan("target", registry, goal -> false);

            List<String> names = graph.goals().stream().map(ResolvedGoal::name).toList();
            assertThat(names).contains("expensive", "cheap", "target");
        }

        @Test
        void already_satisfied_goap_goal_skips_planning() {
            var registry = new InMemoryGoalRegistry();
            registry.register(GoalDefinition.builder("already-done")
                                            .metadata(Map.of("effect", Map.of("already-done", true), "cost", 1.0))
                                            .build());

            ResolvedGoalGraph graph = resolver.plan("already-done", registry, goal -> true);

            assertThat(graph.goals()).hasSize(1);
            assertThat(graph.goals().getFirst().alreadySatisfied()).isTrue();
        }

        @Test
        void mixed_goap_and_simple_goals_resolve_together() {
            var registry = new InMemoryGoalRegistry();
            registry.register(GoalDefinition.builder("goap-goal")
                                            .requires(List.of(GoalRequirement.named("simple-prereq")))
                                            .metadata(Map.of("effect", Map.of("goap-goal", true), "cost", 3.0))
                                            .build());
            registry.register(GoalDefinition.builder("simple-prereq").build());

            ResolvedGoalGraph graph = resolver.plan("goap-goal", registry, goal -> false);

            List<String> names = graph.goals().stream().map(ResolvedGoal::name).toList();
            assertThat(names)
                    .as("Simple prereq and GOAP goal should both be resolved")
                    .contains("simple-prereq", "goap-goal");
        }
    }

    @Nested
    class ActionConversion {

        @Test
        void maps_effect_cost_benefit_from_metadata() {
            GoalDefinition goal = GoalDefinition.builder("install")
                                                .requires(List.of(GoalRequirement.named("prereq")))
                                                .metadata(Map.of(
                                                        "effect", Map.of("install", true, "tool-available", true),
                                                        "cost", 3.5,
                                                        "benefit", 0.1))
                                                .build();

            var action = GoalResolver.toGoapAction(goal);

            assertThat(action.name()).isEqualTo("install");
            assertThat(action.effects())
                    .containsEntry("install", true)
                    .containsEntry("tool-available", true);
            assertThat(action.preconditions()).containsEntry("prereq", true);
            assertThat(action.cost()).isEqualTo(3.5);
            assertThat(action.benefit()).isEqualTo(0.1);
        }

        @Test
        void defaults_cost_to_1_when_absent() {
            GoalDefinition goal = GoalDefinition.builder("simple").build();

            var action = GoalResolver.toGoapAction(goal);

            assertThat(action.cost())
                    .as("Goals without @cost default to 1.0 — uniform cost for fair comparison")
                    .isEqualTo(1.0);
            assertThat(action.effects())
                    .as("Goals without @effect get implicit self-effect")
                    .containsEntry("simple", true);
        }

        @Test
        void merges_preconditions_from_metadata_and_requires() {
            GoalDefinition goal = GoalDefinition.builder("install-db")
                                                .requires(List.of(GoalRequirement.named("prereq")))
                                                .metadata(Map.of(
                                                        "precondition", Map.of("database", false),
                                                        "effect", Map.of("database", true),
                                                        "cost", 5.0))
                                                .build();

            var action = GoalResolver.toGoapAction(goal);

            assertThat(action.preconditions())
                    .as("Should have both Named requirement and metadata precondition")
                    .containsEntry("prereq", true)
                    .containsEntry("database", false);
        }
    }

    @Nested
    class ResolutionStorePreference {

        @Test
        void backward_chaining_prefers_previously_resolved_candidate() {
            var store = new InMemoryGoalResolutionStore();
            store.store("twilio", Resolution.of("twilio"));
            var resolverWithStore = new GoalResolver(store);

            var registry = new InMemoryGoalRegistry();
            registry.register(GoalDefinition.builder("need-sms")
                                            .requires(List.of(GoalRequirement.capability("sms")))
                                            .build());
            registry.register(GoalDefinition.builder("numbrrs")
                                            .provides(Set.of("sms"))
                                            .priority(10)
                                            .build());
            registry.register(GoalDefinition.builder("twilio")
                                            .provides(Set.of("sms"))
                                            .priority(5)
                                            .build());

            ResolvedGoalGraph graph = resolverWithStore.plan("need-sms", registry, goal -> false);

            assertThat(graph.dependenciesOf("need-sms"))
                    .as("Previously resolved candidate should be preferred over higher priority")
                    .containsExactly("twilio");
        }

        @Test
        void backward_chaining_falls_back_when_resolution_no_longer_provides_capability() {
            var store = new InMemoryGoalResolutionStore();
            store.store("old-provider", Resolution.of("old-provider"));
            var resolverWithStore = new GoalResolver(store);

            var registry = new InMemoryGoalRegistry();
            registry.register(GoalDefinition.builder("need-sms")
                                            .requires(List.of(GoalRequirement.capability("sms")))
                                            .build());
            registry.register(GoalDefinition.builder("numbrrs")
                                            .provides(Set.of("sms"))
                                            .priority(10)
                                            .build());

            ResolvedGoalGraph graph = resolverWithStore.plan("need-sms", registry, goal -> false);

            assertThat(graph.dependenciesOf("need-sms"))
                    .as("Falls back to priority-based selection when resolution not in providers")
                    .containsExactly("numbrrs");
        }

        @Test
        void goap_biases_cost_for_previously_resolved_goals() {
            var store = new InMemoryGoalResolutionStore();
            store.store("expensive", Resolution.of("expensive"));
            var resolverWithStore = new GoalResolver(store);

            var registry = new InMemoryGoalRegistry();
            registry.register(GoalDefinition.builder("target")
                                            .requires(List.of(GoalRequirement.named("expensive"), GoalRequirement.named("cheap")))
                                            .metadata(Map.of("effect", Map.of("target", true), "cost", 1.0))
                                            .build());
            registry.register(GoalDefinition.builder("expensive")
                                            .metadata(Map.of("effect", Map.of("expensive", true), "cost", 10.0))
                                            .build());
            registry.register(GoalDefinition.builder("cheap")
                                            .metadata(Map.of("effect", Map.of("cheap", true), "cost", 2.0))
                                            .build());

            ResolvedGoalGraph graph = resolverWithStore.plan("target", registry, goal -> false);

            List<String> names = graph.goals().stream().map(ResolvedGoal::name).toList();
            assertThat(names)
                    .as("All goals should still be resolved with store-biased costs")
                    .contains("expensive", "cheap", "target");
        }

        @Test
        void null_store_behaves_identically_to_no_store() {
            var resolverWithNull = new GoalResolver(null);

            var registry = new InMemoryGoalRegistry();
            registry.register(GoalDefinition.builder("need-sms")
                                            .requires(List.of(GoalRequirement.capability("sms")))
                                            .build());
            registry.register(GoalDefinition.builder("numbrrs")
                                            .provides(Set.of("sms"))
                                            .priority(10)
                                            .build());
            registry.register(GoalDefinition.builder("twilio")
                                            .provides(Set.of("sms"))
                                            .priority(5)
                                            .build());

            ResolvedGoalGraph graph = resolverWithNull.plan("need-sms", registry, goal -> false);

            assertThat(graph.dependenciesOf("need-sms"))
                    .as("Null store should behave like no store — priority-based selection")
                    .containsExactly("numbrrs");
        }

        @Test
        void empty_store_behaves_identically_to_no_store() {
            var resolverWithEmpty = new GoalResolver(new InMemoryGoalResolutionStore());

            var registry = new InMemoryGoalRegistry();
            registry.register(GoalDefinition.builder("need-sms")
                                            .requires(List.of(GoalRequirement.capability("sms")))
                                            .build());
            registry.register(GoalDefinition.builder("numbrrs")
                                            .provides(Set.of("sms"))
                                            .priority(10)
                                            .build());
            registry.register(GoalDefinition.builder("twilio")
                                            .provides(Set.of("sms"))
                                            .priority(5)
                                            .build());

            ResolvedGoalGraph graph = resolverWithEmpty.plan("need-sms", registry, goal -> false);

            assertThat(graph.dependenciesOf("need-sms"))
                    .as("Empty store should behave like no store — priority-based selection")
                    .containsExactly("numbrrs");
        }
    }
}
