package io.casehub.desiredstate.goal.adapter;

import io.casehub.desiredstate.api.CompilationResult;
import io.casehub.desiredstate.api.DesiredStateGraph;
import io.casehub.desiredstate.api.DesiredStateGraphFactory;
import io.casehub.desiredstate.api.NodeId;
import io.casehub.desiredstate.api.NodeStatus;
import io.casehub.desiredstate.api.OrderedStep;
import io.casehub.desiredstate.api.TransitionPlan;
import io.casehub.desiredstate.goal.GoalDefinition;
import io.casehub.desiredstate.goal.InMemoryGoalRegistry;
import io.casehub.desiredstate.goal.ResolvedGoalGraph;
import io.casehub.desiredstate.goal.resolver.BackwardChainingGoalPlanner;
import io.casehub.desiredstate.goal.yaml.GoalDiscovery;
import io.casehub.desiredstate.runtime.DefaultActualStateAdapterRouter;
import io.casehub.desiredstate.runtime.DefaultDesiredStateGraphFactory;
import io.casehub.desiredstate.runtime.DriftPolicyEngine;
import io.casehub.desiredstate.runtime.FaultPolicyEngine;
import io.casehub.desiredstate.runtime.ReconciliationLoop;
import io.casehub.desiredstate.runtime.TransitionPlanner;
import io.casehub.desiredstate.testing.CannedEventSource;
import io.casehub.desiredstate.testing.MockActualStateAdapter;
import io.casehub.desiredstate.testing.MockDriftPolicy;
import io.casehub.desiredstate.testing.MockExemptionStore;
import io.casehub.desiredstate.testing.MockTransitionExecutor;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import static io.casehub.desiredstate.testing.TestTimeouts.AWAIT;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

class GoalReconciliationIntegrationTest {

    private final BackwardChainingGoalPlanner goalPlanner = new BackwardChainingGoalPlanner();
    private final GoalGraphCompiler compiler = new GoalGraphCompiler();
    private final DesiredStateGraphFactory graphFactory = new DefaultDesiredStateGraphFactory();
    private final GoalDiscovery discovery = new GoalDiscovery();

    private MockActualStateAdapter actualAdapter;
    private MockTransitionExecutor executor;
    private MockDriftPolicy driftPolicy;
    private MockExemptionStore exemptionStore;
    private CannedEventSource eventSource;
    private ReconciliationLoop loop;

    private static final Duration TEST_DEBOUNCE = Duration.ofMillis(50);
    private static final Duration TEST_RESYNC = Duration.ofHours(1);

    @BeforeEach
    void setUp() {
        actualAdapter = new MockActualStateAdapter();
        actualAdapter.setHandledTypes(Set.of(GoalNodeSpec.GOAL_NODE_TYPE));
        executor = new MockTransitionExecutor();
        driftPolicy = new MockDriftPolicy();
        exemptionStore = new MockExemptionStore();
        eventSource = new CannedEventSource();

        var adapterRouter = new DefaultActualStateAdapterRouter(List.of(actualAdapter));
        var transitionPlanner = new TransitionPlanner();
        var faultEngine = new FaultPolicyEngine(List.of());

        loop = ReconciliationLoop.builder(transitionPlanner, executor, adapterRouter, faultEngine, eventSource::stream)
                .debounceWindow(TEST_DEBOUNCE)
                .resyncInterval(TEST_RESYNC)
                .driftPolicyEngine(new DriftPolicyEngine(List.of(driftPolicy)))
                .exemptionStore(exemptionStore)
                .build();
    }

    @AfterEach
    void tearDown() {
        loop.shutdown();
    }

    @Test
    void fullPipelineFromYamlGoalsToReconciliationActions() {
        List<GoalDefinition> goals = discovery.discoverFromResources(
                getClass().getClassLoader(),
                List.of("META-INF/desiredstate/goals/install-database.yaml",
                        "META-INF/desiredstate/goals/configure-schema.yaml",
                        "META-INF/desiredstate/goals/start-application.yaml"));
        assertThat(goals).hasSize(3);

        var registry = new InMemoryGoalRegistry();
        goals.forEach(registry::register);

        ResolvedGoalGraph resolved = goalPlanner.plan("start-application", registry, goal -> false);

        CompilationResult result = compiler.compile(resolved, graphFactory);
        assertThat(result).isInstanceOf(CompilationResult.SingleGraph.class);
        DesiredStateGraph graph = ((CompilationResult.SingleGraph) result).graph();
        assertThat(graph.nodes()).hasSize(3);

        actualAdapter.setStatuses(Map.of(
                NodeId.of("install-database"), NodeStatus.ABSENT,
                NodeId.of("configure-schema"), NodeStatus.ABSENT,
                NodeId.of("start-application"), NodeStatus.ABSENT));

        loop.start("test-tenant", graph);

        await().atMost(AWAIT).until(() -> !executor.executedPlans.isEmpty());

        TransitionPlan plan = executor.executedPlans.get(0);
        List<OrderedStep> additions = plan.flatAdditions();
        assertThat(additions).hasSize(3);

        assertThat(additions)
                .extracting(step -> step.node().id())
                .containsExactly(
                        NodeId.of("install-database"),
                        NodeId.of("configure-schema"),
                        NodeId.of("start-application"));

        additions.forEach(step -> {
            assertThat(step.node().type()).isEqualTo(GoalNodeSpec.GOAL_NODE_TYPE);
            assertThat(step.node().spec()).isInstanceOf(GoalNodeSpec.class);
        });
    }

    @Test
    void satisfiedGoalsExcludedFromReconciliation() {
        List<GoalDefinition> goals = discovery.discoverFromResources(
                getClass().getClassLoader(),
                List.of("META-INF/desiredstate/goals/install-database.yaml",
                        "META-INF/desiredstate/goals/configure-schema.yaml",
                        "META-INF/desiredstate/goals/start-application.yaml"));

        var registry = new InMemoryGoalRegistry();
        goals.forEach(registry::register);

        ResolvedGoalGraph resolved = goalPlanner.plan("start-application", registry,
                goal -> goal.name().equals("install-database"));

        CompilationResult result = compiler.compile(resolved, graphFactory);
        DesiredStateGraph graph = ((CompilationResult.SingleGraph) result).graph();
        assertThat(graph.nodes()).hasSize(2);
        assertThat(graph.nodes()).doesNotContainKey(NodeId.of("install-database"));

        actualAdapter.setStatuses(Map.of(
                NodeId.of("configure-schema"), NodeStatus.ABSENT,
                NodeId.of("start-application"), NodeStatus.ABSENT));

        loop.start("test-tenant", graph);

        await().atMost(AWAIT).until(() -> !executor.executedPlans.isEmpty());

        TransitionPlan plan = executor.executedPlans.get(0);
        List<OrderedStep> additions = plan.flatAdditions();
        assertThat(additions).hasSize(2);

        assertThat(additions)
                .extracting(step -> step.node().id())
                .containsExactly(
                        NodeId.of("configure-schema"),
                        NodeId.of("start-application"));
    }

    @Test
    void driftPolicyExemptsNodeFromReconciliation() {
        List<GoalDefinition> goals = discovery.discoverFromResources(
                getClass().getClassLoader(),
                List.of("META-INF/desiredstate/goals/install-database.yaml",
                        "META-INF/desiredstate/goals/configure-schema.yaml",
                        "META-INF/desiredstate/goals/start-application.yaml"));

        var registry = new InMemoryGoalRegistry();
        goals.forEach(registry::register);

        ResolvedGoalGraph resolved = goalPlanner.plan("start-application", registry, goal -> false);
        CompilationResult result = compiler.compile(resolved, graphFactory);
        DesiredStateGraph graph = ((CompilationResult.SingleGraph) result).graph();

        actualAdapter.setStatuses(Map.of(
                NodeId.of("install-database"), NodeStatus.PRESENT,
                NodeId.of("configure-schema"), NodeStatus.PRESENT,
                NodeId.of("start-application"), NodeStatus.DRIFTED));

        var exemption = new io.casehub.desiredstate.api.ExemptionSpec(
                new io.casehub.desiredstate.api.RevertCondition.Never(),
                Map.of("reason", "maintenance window"));
        driftPolicy.setDecision(NodeId.of("start-application"),
                io.casehub.desiredstate.api.DriftDecision.exempt(exemption));

        loop.start("test-tenant", graph);

        await().atMost(AWAIT).pollDelay(200, TimeUnit.MILLISECONDS)
                .untilAsserted(() -> assertThat(executor.executedPlans).isEmpty());

        assertThat(exemptionStore.get("test-tenant", NodeId.of("start-application")))
                .isPresent();
    }
}
