package io.casehub.desiredstate.runtime;

import io.casehub.desiredstate.api.DesiredNode;
import io.casehub.desiredstate.api.DesiredStateEventTypes;
import io.casehub.desiredstate.api.DesiredStateGraph;
import io.casehub.desiredstate.api.DesiredStateGraphFactory;
import io.casehub.desiredstate.api.FaultPolicy;
import io.casehub.desiredstate.api.FaultType;
import io.casehub.desiredstate.api.HumanGating;
import io.casehub.desiredstate.api.InMemoryFaultCountStore;
import io.casehub.desiredstate.api.NodeId;
import io.casehub.desiredstate.api.NodeSpec;
import io.casehub.desiredstate.api.NodeType;
import io.casehub.desiredstate.api.RollbackResolution;
import io.casehub.desiredstate.api.ThresholdFaultPolicy;
import io.casehub.desiredstate.api.TypedFaultPolicy;
import io.casehub.desiredstate.testing.CannedEventSource;
import io.casehub.desiredstate.testing.MockActualStateAdapter;
import io.casehub.desiredstate.testing.MockTransitionExecutor;
import io.cloudevents.CloudEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ReconciliationLoopManualResolutionTest {

    private DesiredStateGraphFactory factory;
    private MockActualStateAdapter actualAdapter;
    private MockTransitionExecutor testExecutor;
    private TransitionPlanner planner;
    private FaultPolicyEngine faultEngine;
    private CannedEventSource testEventSource;
    private ReconciliationLoop loop;
    private final CopyOnWriteArrayList<CloudEvent> emittedEvents = new CopyOnWriteArrayList<>();

    private static final Duration TEST_DEBOUNCE = Duration.ofMillis(50);
    private static final Duration TEST_RESYNC = Duration.ofHours(1);

    record SimpleSpec() implements NodeSpec {
        @Override
        public NodeType nodeType() {
            return NodeType.of("test");
        }
    }

    @BeforeEach
    void setUp() {
        factory = new DefaultDesiredStateGraphFactory();
        actualAdapter = new MockActualStateAdapter();
        actualAdapter.setHandledTypes(Set.of(NodeType.of("test")));
        testExecutor = new MockTransitionExecutor();
        planner = new TransitionPlanner();
        faultEngine = new FaultPolicyEngine(List.of());
        testEventSource = new CannedEventSource();

        var adapterRouter = new DefaultActualStateAdapterRouter(List.of(actualAdapter));
        loop = ReconciliationLoop.builder(planner, testExecutor, adapterRouter, faultEngine, testEventSource::stream)
                .debounceWindow(TEST_DEBOUNCE)
                .resyncInterval(TEST_RESYNC)
                .cloudEventSink(emittedEvents::add)
                .build();
    }

    @AfterEach
    void tearDown() {
        loop.shutdown();
    }

    private DesiredStateGraph graphWith(String... nodeIds) {
        var nodes = java.util.Arrays.stream(nodeIds)
                .map(id -> new DesiredNode(NodeId.of(id), new SimpleSpec(), HumanGating.NONE))
                .toList();
        return factory.of(nodes, List.of());
    }

    @Test
    void manuallyResolvedRemovesNodeFromDesiredGraph() {
        DesiredStateGraph graph = graphWith("node-a", "node-b");
        loop.start("t1", graph);

        loop.resolveRollbackFailure("t1", "node-a", RollbackResolution.MANUALLY_RESOLVED, "operator");

        DesiredStateGraph current = loop.getDesired("t1");
        assertThat(current.nodes()).doesNotContainKey(NodeId.of("node-a"));
        assertThat(current.nodes()).containsKey(NodeId.of("node-b"));
    }

    @Test
    void forceAbsentRemovesNodeFromDesiredGraph() {
        DesiredStateGraph graph = graphWith("node-a", "node-b");
        loop.start("t1", graph);

        loop.resolveRollbackFailure("t1", "node-a", RollbackResolution.FORCE_ABSENT, "admin");

        DesiredStateGraph current = loop.getDesired("t1");
        assertThat(current.nodes()).doesNotContainKey(NodeId.of("node-a"));
        assertThat(current.nodes()).containsKey(NodeId.of("node-b"));
    }

    @Test
    void skipCleanupLeavesNodeInDesiredGraph() {
        DesiredStateGraph graph = graphWith("node-a", "node-b");
        loop.start("t1", graph);

        loop.resolveRollbackFailure("t1", "node-a", RollbackResolution.SKIP_CLEANUP, "operator");

        DesiredStateGraph current = loop.getDesired("t1");
        assertThat(current.nodes()).containsKey(NodeId.of("node-a"));
        assertThat(current.nodes()).containsKey(NodeId.of("node-b"));
    }

    @Test
    void skipCleanupResetsFaultCounts() {
        var faultCountStore = new InMemoryFaultCountStore();
        var reviewType      = NodeType.of("test:review");
        var policy = ThresholdFaultPolicy.builder()
                                         .faultTypes(Set.of(FaultType.PROVISION_FAILED))
                                         .tier(3, TypedFaultPolicy.of(reviewType, FaultPolicy.addReviewNode(
                                                 (event, graph) -> new SimpleSpec())))
                                         .faultCountStore(faultCountStore)
                                         .namespace("test-ns")
                                         .build();
        var faultEngineWithPolicy = new FaultPolicyEngine(List.of(policy));
        var adapterRouter         = new DefaultActualStateAdapterRouter(List.of(actualAdapter));
        var loopWithPolicy = ReconciliationLoop.builder(
                                                       planner, testExecutor, adapterRouter, faultEngineWithPolicy, testEventSource::stream)
                                               .debounceWindow(TEST_DEBOUNCE)
                                               .resyncInterval(TEST_RESYNC)
                                               .cloudEventSink(emittedEvents::add)
                                               .build();

        try {
            DesiredStateGraph graph = graphWith("node-a");
            loopWithPolicy.start("t1", graph);

            // Drive up fault count to 2
            var nodeId = NodeId.of("node-a");
            faultCountStore.incrementAndGet("test-ns", "t1", nodeId);
            faultCountStore.incrementAndGet("test-ns", "t1", nodeId);
            assertThat(faultCountStore.getCount("test-ns", "t1", nodeId)).isEqualTo(2);

            loopWithPolicy.resolveRollbackFailure("t1", "node-a", RollbackResolution.SKIP_CLEANUP, "operator");

            assertThat(faultCountStore.getCount("test-ns", "t1", nodeId))
                    .as("SKIP_CLEANUP should reset fault counts so next faults start fresh")
                    .isEqualTo(0);
        } finally {
            loopWithPolicy.shutdown();
        }
    }


    @Test
    void resolutionEmitsCloudEvent() {
        DesiredStateGraph graph = graphWith("node-a");
        loop.start("t1", graph);
        emittedEvents.clear();

        loop.resolveRollbackFailure("t1", "node-a", RollbackResolution.MANUALLY_RESOLVED, "operator");

        assertThat(emittedEvents).anySatisfy(event -> {
            assertThat(event.getType()).isEqualTo(DesiredStateEventTypes.ROLLBACK_MANUALLY_RESOLVED);
            assertThat(event.getSubject()).isEqualTo("node-a");
        });
    }

    @Test
    void resolutionCloudEventContainsIdentity() {
        DesiredStateGraph graph = graphWith("node-a");
        loop.start("t1", graph);
        emittedEvents.clear();

        loop.resolveRollbackFailure("t1", "node-a", RollbackResolution.FORCE_ABSENT, "security-team");

        CloudEvent event = emittedEvents.stream()
                .filter(e -> e.getType().equals(DesiredStateEventTypes.ROLLBACK_MANUALLY_RESOLVED))
                .findFirst()
                .orElseThrow();
        assertThat(event.getExtension("tenancyid")).isEqualTo("t1");
    }

    @Test
    void resolutionRejectsUnknownNode() {
        DesiredStateGraph graph = graphWith("node-a");
        loop.start("t1", graph);

        assertThatThrownBy(() ->
                loop.resolveRollbackFailure("t1", "nonexistent", RollbackResolution.MANUALLY_RESOLVED, "op"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("nonexistent");
    }

    @Test
    void resolutionRejectsUnknownTenant() {
        assertThatThrownBy(() ->
                loop.resolveRollbackFailure("unknown", "node-a", RollbackResolution.MANUALLY_RESOLVED, "op"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("unknown");
    }
}
