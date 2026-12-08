package io.casehub.desiredstate.persistence.jpa;

import io.casehub.desiredstate.api.DesiredNode;
import io.casehub.desiredstate.api.DesiredStateGraph;
import io.casehub.desiredstate.api.HumanGating;
import io.casehub.desiredstate.api.NodeId;
import io.casehub.desiredstate.api.NodeSpec;
import io.casehub.desiredstate.api.NodeStatus;
import io.casehub.desiredstate.api.NodeType;
import io.casehub.desiredstate.runtime.DefaultActualStateAdapterRouter;
import io.casehub.desiredstate.runtime.DefaultDesiredStateGraphFactory;
import io.casehub.desiredstate.runtime.DriftPolicyEngine;
import io.casehub.desiredstate.runtime.FaultPolicyEngine;
import io.casehub.desiredstate.runtime.ReconciliationLoop;
import io.casehub.desiredstate.runtime.TransitionPlanner;
import io.casehub.desiredstate.testing.CannedEventSource;
import io.casehub.desiredstate.testing.MockActualStateAdapter;
import io.casehub.desiredstate.testing.MockExemptionStore;
import io.casehub.desiredstate.testing.MockTransitionExecutor;
import io.quarkus.arc.Arc;
import io.quarkus.arc.ManagedContext;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

import static io.casehub.desiredstate.testing.TestTimeouts.AWAIT;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

@QuarkusTest
class CdiRequestContextIntegrationTest {

    private static final NodeType TEST_TYPE = NodeType.of("test");

    @Inject
    JpaReconciliationStateStore stateStore;

    private ReconciliationLoop loop;

    @AfterEach
    void tearDown() {
        if (loop != null) loop.shutdown();
        stateStore.remove("t1");
    }

    @Test
    void jpaStoreWorksOnSchedulerThreadWithCdiContext() {
        var actualAdapter = new MockActualStateAdapter();
        actualAdapter.setHandledTypes(Set.of(TEST_TYPE));
        actualAdapter.setStatuses(Map.of(
                NodeId.of("n1"), NodeStatus.ABSENT));

        var executor = new MockTransitionExecutor();
        var eventSource = new CannedEventSource();
        var adapterRouter = new DefaultActualStateAdapterRouter(List.of(actualAdapter));

        loop = ReconciliationLoop.builder(
                        new TransitionPlanner(), executor, adapterRouter,
                        new FaultPolicyEngine(List.of()), eventSource::stream)
                .debounceWindow(Duration.ofMillis(50))
                .resyncInterval(Duration.ofHours(1))
                .driftPolicyEngine(new DriftPolicyEngine(List.of()))
                .exemptionStore(new MockExemptionStore())
                .reconciliationStateStore(stateStore)
                .schedulerContextRunner(cdiRequestContextRunner())
                .build();

        DesiredStateGraph graph = new DefaultDesiredStateGraphFactory().of(
                List.of(new DesiredNode(NodeId.of("n1"), new TestSpec(), HumanGating.NONE)),
                List.of());

        loop.start("t1", graph);

        await().atMost(AWAIT).until(() -> !executor.executedPlans.isEmpty());

        await().atMost(AWAIT).until(() -> {
            ManagedContext ctx = Arc.container().requestContext();
            ctx.activate();
            try {
                return stateStore.load("t1").isPresent();
            } finally {
                ctx.deactivate();
            }
        });

        ManagedContext ctx = Arc.container().requestContext();
        ctx.activate();
        try {
            DesiredStateGraph stored = stateStore.load("t1").orElseThrow();
            assertThat(stored.nodes()).containsKey(NodeId.of("n1"));
        } finally {
            ctx.deactivate();
        }
    }

    private static Consumer<Runnable> cdiRequestContextRunner() {
        return task -> {
            ManagedContext requestContext = Arc.container().requestContext();
            if (requestContext.isActive()) {
                task.run();
            } else {
                requestContext.activate();
                try {
                    task.run();
                } finally {
                    requestContext.deactivate();
                }
            }
        };
    }

    private record TestSpec() implements NodeSpec {
        @Override
        public NodeType nodeType() {
            return TEST_TYPE;
        }
    }
}
