package io.casehub.desiredstate.goal.playbook;

import io.casehub.desiredstate.api.HumanGating;
import io.casehub.desiredstate.goal.GoalDefinition;
import io.casehub.desiredstate.goal.InMemoryGoalRegistry;
import io.casehub.desiredstate.goal.ResolvedGoalGraph;
import io.casehub.desiredstate.goal.resolver.GoalResolver;
import io.casehub.desiredstate.goal.yaml.GoalDiscovery;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class GoalPreFlightIntegrationTest {

    private InMemoryGoalRegistry registry;
    private GoalResolver resolver;
    private GoalPreFlightAdapter adapter;

    @BeforeEach
    void setUp() {
        GoalDiscovery discovery = new GoalDiscovery();
        List<GoalDefinition> goals = discovery.discover(
                Thread.currentThread().getContextClassLoader());

        registry = new InMemoryGoalRegistry();
        goals.forEach(registry::register);

        resolver = new GoalResolver();
        adapter = new GoalPreFlightAdapter();
    }

    @Nested
    class FullChain {

        @Test
        void resolves_all_goals_and_produces_steps_in_dependency_order() {
            ResolvedGoalGraph graph = resolver.plan(
                    "signal-registered", registry, goal -> false);

            assertThat(graph.goals())
                    .as("Resolution chain: cli-installed, cli-running, phone-manual, registered")
                    .hasSize(4);

            PreFlightSequence seq = adapter.adapt(graph);

            assertThat(seq.isEmpty()).isFalse();

            List<String> goalOrder = seq.steps().stream()
                    .map(PreFlightStep::goalName)
                    .distinct()
                    .toList();

            int cliInstalledIdx = goalOrder.indexOf("signal-cli-installed");
            int cliRunningIdx = goalOrder.indexOf("signal-cli-running");
            int registeredIdx = goalOrder.indexOf("signal-registered");

            assertThat(cliInstalledIdx)
                    .as("signal-cli-installed steps must appear before signal-cli-running")
                    .isLessThan(cliRunningIdx);
            assertThat(cliRunningIdx)
                    .as("signal-cli-running steps must appear before signal-registered")
                    .isLessThan(registeredIdx);
        }

        @Test
        void skips_steps_for_satisfied_goals() {
            Set<String> satisfied = Set.of("signal-cli-installed");
            ResolvedGoalGraph graph = resolver.plan(
                    "signal-registered", registry,
                    goal -> satisfied.contains(goal.name()));

            PreFlightSequence seq = adapter.adapt(graph);

            List<String> goalNames = seq.steps().stream()
                    .map(PreFlightStep::goalName)
                    .distinct()
                    .toList();

            assertThat(goalNames)
                    .as("Satisfied goal should not appear in pre-flight steps")
                    .doesNotContain("signal-cli-installed");
            assertThat(goalNames)
                    .as("Unsatisfied goals should still produce steps")
                    .contains("signal-cli-running", "signal-registered");
        }

        @Test
        void preserves_human_gating_on_registered_goal() {
            ResolvedGoalGraph graph = resolver.plan(
                    "signal-registered", registry, goal -> false);

            var registered = graph.goals().stream()
                    .filter(g -> g.name().equals("signal-registered"))
                    .findFirst()
                    .orElseThrow();

            assertThat(registered.definition().humanGating())
                    .as("signal-registered should have PROVISION_ONLY gating from #@approval-required")
                    .isEqualTo(HumanGating.PROVISION_ONLY);
        }

        @Test
        void empty_sequence_when_all_goals_satisfied() {
            ResolvedGoalGraph graph = resolver.plan(
                    "signal-registered", registry, goal -> true);

            PreFlightSequence seq = adapter.adapt(graph);

            assertThat(seq.isEmpty())
                    .as("All goals satisfied — no pre-flight steps needed")
                    .isTrue();
        }
    }

    @Nested
    class CapabilityResolution {

        @Test
        void picks_highest_priority_provider_for_signal_number() {
            ResolvedGoalGraph graph = resolver.plan(
                    "signal-registered", registry, goal -> false);

            assertThat(graph.goals().stream()
                    .map(g -> g.name())
                    .toList())
                    .as("Higher priority provider (manual=10) should be in the graph")
                    .contains("signal-phone-manual");

            assertThat(graph.dependenciesOf("signal-registered"))
                    .as("signal-registered requires signal-number capability — resolved to signal-phone-manual")
                    .contains("signal-phone-manual");
        }

        @Test
        void sub_qualifier_threads_through_resolution() {
            ResolvedGoalGraph graph = resolver.plan(
                    "signal-phone-from-provider", registry, goal -> false);

            assertThat(graph.dependenciesOf("signal-phone-from-provider"))
                    .as("signal-phone-from-provider requires sms/receive — should depend on sms-receive")
                    .contains("sms-receive");
        }
    }
}
