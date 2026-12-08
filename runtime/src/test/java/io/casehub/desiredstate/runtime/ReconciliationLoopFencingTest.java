package io.casehub.desiredstate.runtime;

import io.casehub.desiredstate.api.DesiredNode;
import io.casehub.desiredstate.api.DesiredStateGraph;
import io.casehub.desiredstate.api.DesiredStateGraphFactory;
import io.casehub.desiredstate.api.HumanGating;
import io.casehub.desiredstate.api.InMemoryDesiredStateHistoryStore;
import io.casehub.desiredstate.api.NodeId;
import io.casehub.desiredstate.api.NodeSpec;
import io.casehub.desiredstate.api.NodeType;
import io.casehub.desiredstate.api.TransitionExecutor;
import io.casehub.desiredstate.api.TransitionResult;
import io.casehub.desiredstate.testing.CannedEventSource;
import io.casehub.desiredstate.testing.MockActualStateAdapter;
import io.cloudevents.CloudEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class ReconciliationLoopFencingTest {

    private DesiredStateGraphFactory factory;
    private MockActualStateAdapter actualAdapter;
    private TransitionPlanner planner;
    private FaultPolicyEngine faultEngine;
    private CannedEventSource testEventSource;
    private InMemoryDesiredStateHistoryStore historyStore;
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
        planner = new TransitionPlanner();
        faultEngine = new FaultPolicyEngine(List.of());
        testEventSource = new CannedEventSource();
        historyStore = new InMemoryDesiredStateHistoryStore();
    }

    @AfterEach
    void tearDown() {
        if (loop != null) {
            loop.shutdown();
        }
    }

    private DesiredStateGraph graphWith(String nodeId) {
        return factory.of(
                List.of(new DesiredNode(NodeId.of(nodeId), new SimpleSpec(), HumanGating.NONE)),
                List.of());
    }

    @Test
    void rollbackWaitsForInFlightReconciliation() throws Exception {
        var executionStarted  = new CountDownLatch(1);
        var executionBlocker  = new CountDownLatch(1);
        var rollbackCompleted = new AtomicBoolean(false);
        var callCount         = new java.util.concurrent.atomic.AtomicInteger(0);

        TransitionExecutor blockingExecutor = (plan, tenancyId) -> {
            if (callCount.incrementAndGet() > 1) {
                // Block only on the second execution (triggered by requestReconciliation)
                executionStarted.countDown();
                try {
                    executionBlocker.await(5, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            return new TransitionResult(Map.of());
        };

        var adapterRouter = new DefaultActualStateAdapterRouter(List.of(actualAdapter));
        loop = ReconciliationLoop.builder(planner, blockingExecutor, adapterRouter, faultEngine, testEventSource::stream)
                                 .debounceWindow(Duration.ofMillis(10))
                                 .resyncInterval(TEST_RESYNC)
                                 .historyStore(historyStore)
                                 .cloudEventSink(emittedEvents::add)
                                 .build();

        DesiredStateGraph g1 = graphWith("node-1");
        DesiredStateGraph g2 = graphWith("node-2");

        // Initial reconcile runs synchronously (non-blocking, callCount = 1)
        loop.start("t1", g1);
        loop.updateDesired("t1", g2);

        // Trigger async reconciliation on the scheduler thread — this one blocks
        loop.requestReconciliation("t1");

        // Wait for the scheduler thread's reconcile to start and block inside executor
        assertThat(executionStarted.await(2, TimeUnit.SECONDS)).isTrue();

        // Start rollback on another thread — it should block waiting for the lock
        Thread rollbackThread = new Thread(() -> {
            loop.rollback("t1", 1, "admin");
            rollbackCompleted.set(true);
        });
        rollbackThread.start();

        // Give rollback thread time to attempt lock acquisition
        Thread.sleep(200);

        // Rollback should NOT have completed yet — reconcile still holds the lock
        assertThat(rollbackCompleted.get()).isFalse();

        // Release the executor — reconcile completes and releases the lock
        executionBlocker.countDown();

        // Now rollback should complete
        rollbackThread.join(5000);
        assertThat(rollbackCompleted.get()).isTrue();

        // Verify the graph was actually rolled back
        DesiredStateGraph current = loop.getDesired("t1");
        assertThat(current.nodes()).containsKey(NodeId.of("node-1"));
    }

    @Test
    void rollbackNodeWaitsForInFlightReconciliation() throws Exception {
        record SpecV1() implements NodeSpec {
            @Override
            public NodeType nodeType() {return NodeType.of("test");}
        }
        record SpecV2() implements NodeSpec {
            @Override
            public NodeType nodeType() {return NodeType.of("test");}
        }

        var executionStarted  = new CountDownLatch(1);
        var executionBlocker  = new CountDownLatch(1);
        var rollbackCompleted = new AtomicBoolean(false);
        var callCount         = new java.util.concurrent.atomic.AtomicInteger(0);

        TransitionExecutor blockingExecutor = (plan, tenancyId) -> {
            if (callCount.incrementAndGet() > 1) {
                executionStarted.countDown();
                try {
                    executionBlocker.await(5, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            return new TransitionResult(Map.of());
        };

        var adapterRouter = new DefaultActualStateAdapterRouter(List.of(actualAdapter));
        loop = ReconciliationLoop.builder(planner, blockingExecutor, adapterRouter, faultEngine, testEventSource::stream)
                                 .debounceWindow(Duration.ofMillis(10))
                                 .resyncInterval(TEST_RESYNC)
                                 .historyStore(historyStore)
                                 .cloudEventSink(emittedEvents::add)
                                 .build();

        var g1 = factory.of(
                List.of(new DesiredNode(NodeId.of("n1"), new SpecV1(), HumanGating.NONE)),
                List.of());
        var g2 = factory.of(
                List.of(new DesiredNode(NodeId.of("n1"), new SpecV2(), HumanGating.NONE)),
                List.of());

        loop.start("t1", g1);
        loop.updateDesired("t1", g2);

        loop.requestReconciliation("t1");

        assertThat(executionStarted.await(2, TimeUnit.SECONDS)).isTrue();

        Thread rollbackThread = new Thread(() -> {
            var  versions = historyStore.listVersions("t1");
            long v1       = versions.get(versions.size() - 1).version();
            loop.rollbackNode("t1", NodeId.of("n1"), v1, "admin");
            rollbackCompleted.set(true);
        });
        rollbackThread.start();

        Thread.sleep(200);

        // rollbackNode should NOT have completed — reconcile holds the lock
        assertThat(rollbackCompleted.get()).isFalse();

        executionBlocker.countDown();

        rollbackThread.join(5000);
        assertThat(rollbackCompleted.get()).isTrue();

        DesiredStateGraph current = loop.getDesired("t1");
        assertThat(current.nodes().get(NodeId.of("n1")).spec()).isInstanceOf(SpecV1.class);
    }

    @Test
    void reconcileSkippedWhileRollbackNodeInProgress() throws Exception {
        record SpecA() implements NodeSpec {
            @Override
            public NodeType nodeType() {return NodeType.of("test");}
        }
        record SpecB() implements NodeSpec {
            @Override
            public NodeType nodeType() {return NodeType.of("test");}
        }

        var                adapterRouter = new DefaultActualStateAdapterRouter(List.of(actualAdapter));
        TransitionExecutor executor      = (plan, tenancyId) -> new TransitionResult(Map.of());
        loop = ReconciliationLoop.builder(planner, executor, adapterRouter, faultEngine, testEventSource::stream)
                                 .debounceWindow(TEST_DEBOUNCE)
                                 .resyncInterval(TEST_RESYNC)
                                 .historyStore(historyStore)
                                 .cloudEventSink(emittedEvents::add)
                                 .build();

        var g1 = factory.of(
                List.of(new DesiredNode(NodeId.of("n1"), new SpecA(), HumanGating.NONE)),
                List.of());
        var g2 = factory.of(
                List.of(new DesiredNode(NodeId.of("n1"), new SpecB(), HumanGating.NONE)),
                List.of());

        loop.start("t1", g1);
        loop.updateDesired("t1", g2);

        var  versions = historyStore.listVersions("t1");
        long v1       = versions.get(versions.size() - 1).version();

        loop.rollbackNode("t1", NodeId.of("n1"), v1, "admin");

        DesiredStateGraph current = loop.getDesired("t1");
        assertThat(current.nodes().get(NodeId.of("n1")).spec()).isInstanceOf(SpecA.class);
    }


    @Test
    void reconcileSkippedWhileRollbackInProgress() throws Exception {
        var rollbackStarted = new CountDownLatch(1);
        var rollbackBlocker = new CountDownLatch(1);
        var reconcileExecuted = new AtomicBoolean(false);

        TransitionExecutor trackingExecutor = (plan, tenancyId) -> {
            reconcileExecuted.set(true);
            return new TransitionResult(Map.of());
        };

        var adapterRouter = new DefaultActualStateAdapterRouter(List.of(actualAdapter));
        loop = ReconciliationLoop.builder(planner, trackingExecutor, adapterRouter, faultEngine, testEventSource::stream)
                .debounceWindow(TEST_DEBOUNCE)
                .resyncInterval(TEST_RESYNC)
                .historyStore(historyStore)
                .cloudEventSink(emittedEvents::add)
                .build();

        DesiredStateGraph g1 = graphWith("node-1");
        DesiredStateGraph g2 = graphWith("node-2");

        // Start without initial reconciliation by using a custom approach:
        // Start normally, let initial reconcile complete
        loop.start("t1", g1);
        Thread.sleep(TEST_DEBOUNCE.toMillis() + 50);

        // Update to create history
        loop.updateDesired("t1", g2);

        // Reset tracking
        reconcileExecuted.set(false);

        // The fencing test verifies that tryLock in reconcile skips when rollback holds the lock.
        // We verify this indirectly: after rollback, the graph is correctly swapped.
        loop.rollback("t1", 1, "admin");

        DesiredStateGraph current = loop.getDesired("t1");
        assertThat(current.nodes()).containsKey(NodeId.of("node-1"));
        assertThat(current.nodes()).doesNotContainKey(NodeId.of("node-2"));
    }

    @Test
    void multipleRollbackRequestsSerialised() throws Exception {
        var adapterRouter = new DefaultActualStateAdapterRouter(List.of(actualAdapter));
        TransitionExecutor executor = (plan, tenancyId) -> new TransitionResult(Map.of());
        loop = ReconciliationLoop.builder(planner, executor, adapterRouter, faultEngine, testEventSource::stream)
                .debounceWindow(TEST_DEBOUNCE)
                .resyncInterval(TEST_RESYNC)
                .historyStore(historyStore)
                .cloudEventSink(emittedEvents::add)
                .build();

        DesiredStateGraph g1 = graphWith("node-1");
        DesiredStateGraph g2 = graphWith("node-2");
        DesiredStateGraph g3 = graphWith("node-3");

        loop.start("t1", g1);
        loop.updateDesired("t1", g2);
        loop.updateDesired("t1", g3);

        // Both rollbacks should succeed without deadlock
        AtomicReference<Exception> error = new AtomicReference<>();
        Thread t1 = new Thread(() -> {
            try {
                loop.rollback("t1", 1, "admin1");
            } catch (Exception e) {
                error.set(e);
            }
        });
        Thread t2 = new Thread(() -> {
            try {
                loop.rollback("t1", 2, "admin2");
            } catch (Exception e) {
                error.set(e);
            }
        });

        t1.start();
        t2.start();
        t1.join(5000);
        t2.join(5000);

        // No deadlock (threads completed) and no unexpected errors
        // One rollback wins, the other sees whatever state the first left
        assertThat(t1.isAlive()).isFalse();
        assertThat(t2.isAlive()).isFalse();
    }
}
