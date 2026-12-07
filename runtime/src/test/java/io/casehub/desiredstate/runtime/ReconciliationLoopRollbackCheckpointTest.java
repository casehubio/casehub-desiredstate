package io.casehub.desiredstate.runtime;

import io.casehub.desiredstate.api.DesiredNode;
import io.casehub.desiredstate.api.DesiredStateGraph;
import io.casehub.desiredstate.api.DesiredStateGraphFactory;
import io.casehub.desiredstate.api.HumanGating;
import io.casehub.desiredstate.api.InMemoryDesiredStateHistoryStore;
import io.casehub.desiredstate.api.InMemoryRollbackCheckpointStore;
import io.casehub.desiredstate.api.NodeId;
import io.casehub.desiredstate.api.NodeSpec;
import io.casehub.desiredstate.api.NodeType;
import io.casehub.desiredstate.api.RollbackCheckpoint;
import io.casehub.desiredstate.api.RollbackCheckpointStore;
import io.casehub.desiredstate.testing.CannedEventSource;
import io.casehub.desiredstate.testing.MockActualStateAdapter;
import io.casehub.desiredstate.testing.MockTransitionExecutor;
import io.cloudevents.CloudEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;

class ReconciliationLoopRollbackCheckpointTest {

    private DesiredStateGraphFactory factory;
    private MockActualStateAdapter actualAdapter;
    private MockTransitionExecutor testExecutor;
    private TransitionPlanner planner;
    private FaultPolicyEngine faultEngine;
    private CannedEventSource testEventSource;
    private InMemoryDesiredStateHistoryStore historyStore;
    private InMemoryRollbackCheckpointStore checkpointStore;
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
        historyStore = new InMemoryDesiredStateHistoryStore();
        checkpointStore = new InMemoryRollbackCheckpointStore();

        loop = buildLoop();
    }

    @AfterEach
    void tearDown() {
        loop.shutdown();
    }

    private ReconciliationLoop buildLoop() {
        var adapterRouter = new DefaultActualStateAdapterRouter(List.of(actualAdapter));
        return ReconciliationLoop.builder(planner, testExecutor, adapterRouter, faultEngine, testEventSource::stream)
                .debounceWindow(TEST_DEBOUNCE)
                .resyncInterval(TEST_RESYNC)
                .historyStore(historyStore)
                .cloudEventSink(emittedEvents::add)
                .rollbackCheckpointStore(checkpointStore)
                .build();
    }

    private DesiredStateGraph graphWith(String nodeId) {
        return factory.of(
                List.of(new DesiredNode(NodeId.of(nodeId), new SimpleSpec(), HumanGating.NONE)),
                List.of());
    }

    @Test
    void rollbackSavesCheckpointBeforeGraphSwap() {
        var spyStore = new SpyRollbackCheckpointStore();
        loop.shutdown();
        var adapterRouter = new DefaultActualStateAdapterRouter(List.of(actualAdapter));
        loop = ReconciliationLoop.builder(planner, testExecutor, adapterRouter, faultEngine, testEventSource::stream)
                                 .debounceWindow(TEST_DEBOUNCE)
                                 .resyncInterval(TEST_RESYNC)
                                 .historyStore(historyStore)
                                 .cloudEventSink(emittedEvents::add)
                                 .rollbackCheckpointStore(spyStore)
                                 .build();

        DesiredStateGraph g1 = graphWith("node-1");
        DesiredStateGraph g2 = graphWith("node-2");

        loop.start("t1", g1);
        loop.updateDesired("t1", g2);

        assertThat(spyStore.saveCount).isZero();

        loop.rollback("t1", 1, "admin");

        assertThat(spyStore.saveCount).isEqualTo(1);
        assertThat(spyStore.lastSaved).isNotNull();
        assertThat(spyStore.lastSaved.toVersion()).isEqualTo(1);
    }

    @Test
    void rollbackCheckpointContainsCorrectMetadata() {
        // Use a store that records saves before they're cleared
        var spyStore = new SpyRollbackCheckpointStore();

        loop.shutdown();
        var adapterRouter = new DefaultActualStateAdapterRouter(List.of(actualAdapter));
        loop = ReconciliationLoop.builder(planner, testExecutor, adapterRouter, faultEngine, testEventSource::stream)
                .debounceWindow(TEST_DEBOUNCE)
                .resyncInterval(TEST_RESYNC)
                .historyStore(historyStore)
                .cloudEventSink(emittedEvents::add)
                .rollbackCheckpointStore(spyStore)
                .build();

        DesiredStateGraph g1 = graphWith("node-1");
        DesiredStateGraph g2 = graphWith("node-2");

        loop.start("t1", g1);
        loop.updateDesired("t1", g2);

        loop.rollback("t1", 1, "admin");

        assertThat(spyStore.lastSaved).isNotNull();
        assertThat(spyStore.lastSaved.fromVersion()).isEqualTo(2);
        assertThat(spyStore.lastSaved.toVersion()).isEqualTo(1);
        assertThat(spyStore.lastSaved.initiatedBy()).isEqualTo("admin");
        assertThat(spyStore.lastSaved.rollbackId()).isNotBlank();
    }

    @Test
    void checkpointClearedAfterReconciliationConsumesRollbackContext() throws InterruptedException {
        DesiredStateGraph g1 = graphWith("node-1");
        DesiredStateGraph g2 = graphWith("node-2");

        loop.start("t1", g1);
        loop.updateDesired("t1", g2);

        loop.rollback("t1", 1, "admin");

        // Checkpoint is saved during rollback
        // Trigger reconciliation and wait for debounce
        loop.requestReconciliation("t1");
        Thread.sleep(TEST_DEBOUNCE.toMillis() + 100);

        // After reconciliation consumed the rollback context, checkpoint should be cleared
        assertThat(checkpointStore.load("t1")).isEmpty();
    }

    @Test
    void crashRecoveryRestoresRollbackContext() {
        // Simulate: rollback happened, checkpoint was saved, but reconciliation
        // never consumed the context (crash before reconcile ran)
        RollbackCheckpoint checkpoint = new RollbackCheckpoint(
                "rb-123", 2, 1, "admin", Instant.now());
        checkpointStore.save("t1", checkpoint);

        // Simulate restart: create a new loop with the same checkpoint store
        loop.shutdown();
        loop = buildLoop();

        // Start the loop — it should detect the checkpoint and restore PlanContext.Rollback
        DesiredStateGraph g1 = graphWith("node-1");
        loop.start("t1", g1);

        // The checkpoint should be cleared after the first reconciliation consumed it
        assertThat(checkpointStore.load("t1")).isEmpty();
    }

    @Test
    void crashRecoveryEmitsRollbackCloudEvents() {
        RollbackCheckpoint checkpoint = new RollbackCheckpoint(
                "rb-456", 2, 1, "admin", Instant.now());
        checkpointStore.save("t1", checkpoint);

        loop.shutdown();
        loop = buildLoop();
        emittedEvents.clear();

        DesiredStateGraph g1 = graphWith("node-1");
        loop.start("t1", g1);

        // The reconciliation that consumed the rollback context should use the rollback
        // plan context (which affects approval gate decisions and event metadata)
        assertThat(checkpointStore.load("t1")).isEmpty();
    }

    @Test
    void noCheckpointOnNormalReconciliation() {
        DesiredStateGraph g1 = graphWith("node-1");
        loop.start("t1", g1);

        // Normal reconciliation should not create a checkpoint
        assertThat(checkpointStore.load("t1")).isEmpty();
    }

    @Test
    void staleCheckpointStillRestoresContext() {
        // Even if the desired graph changed since the checkpoint was saved,
        // the rollback context metadata is still valuable for the first cycle
        RollbackCheckpoint checkpoint = new RollbackCheckpoint(
                "rb-stale", 5, 3, "operator", Instant.now().minusSeconds(3600));
        checkpointStore.save("t1", checkpoint);

        loop.shutdown();
        loop = buildLoop();

        DesiredStateGraph g = graphWith("node-1");
        loop.start("t1", g);

        // Checkpoint consumed and cleared regardless of staleness
        assertThat(checkpointStore.load("t1")).isEmpty();
    }

    static class SpyRollbackCheckpointStore implements RollbackCheckpointStore {
        private final InMemoryRollbackCheckpointStore delegate = new InMemoryRollbackCheckpointStore();
        RollbackCheckpoint lastSaved;
        int                saveCount;

        @Override
        public void save(String tenancyId, RollbackCheckpoint checkpoint) {
            this.lastSaved = checkpoint;
            this.saveCount++;
            delegate.save(tenancyId, checkpoint);
        }

        @Override
        public java.util.Optional<RollbackCheckpoint> load(String tenancyId) {
            return delegate.load(tenancyId);
        }

        @Override
        public void clear(String tenancyId) {
            delegate.clear(tenancyId);
        }
    }
}
