package io.casehub.desiredstate.goal.spring;

import io.casehub.desiredstate.goal.ConsumedOutput;
import io.casehub.desiredstate.goal.GoalDefinition;
import io.casehub.desiredstate.goal.GoalEdge;
import io.casehub.desiredstate.goal.GoalInvalidationCheckRegistry;
import io.casehub.desiredstate.goal.GoalInvalidationEngine;
import io.casehub.desiredstate.goal.GoalOutput;
import io.casehub.desiredstate.goal.GoalPlanner;
import io.casehub.desiredstate.goal.GoalRegistry;
import io.casehub.desiredstate.goal.GoalRequirement;
import io.casehub.desiredstate.goal.GoalResolutionStore;
import io.casehub.desiredstate.goal.GoalStateEvaluator;
import io.casehub.desiredstate.goal.ImpactKind;
import io.casehub.desiredstate.goal.InMemoryGoalResolutionStore;
import io.casehub.desiredstate.goal.Resolution;
import io.casehub.desiredstate.goal.ResolutionChanged;
import io.casehub.desiredstate.goal.ResolvedGoal;
import io.casehub.desiredstate.goal.ResolvedGoalGraph;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class SpringGoalInvalidationObserverTest {

    private GoalInvalidationEngine engine;
    private GoalResolutionStore resolutionStore;
    private CountDownLatch replanLatch;
    private AtomicReference<ResolvedGoalGraph> lastPlannedGraph;
    private SpringGoalInvalidationObserver observer;

    @BeforeEach
    void setUp() {
        engine = new GoalInvalidationEngine(new GoalInvalidationCheckRegistry(List.of()));
        resolutionStore = new InMemoryGoalResolutionStore();
        lastPlannedGraph = new AtomicReference<>();
        replanLatch = new CountDownLatch(1);

        GoalPlanner planner = (tg, reg, eval) -> {
            ResolvedGoalGraph g = new ResolvedGoalGraph(List.of(), List.of());
            lastPlannedGraph.set(g);
            replanLatch.countDown();
            return g;
        };
        GoalRegistry registry = new io.casehub.desiredstate.goal.InMemoryGoalRegistry();
        GoalStateEvaluator evaluator = goal -> false;

        observer = new SpringGoalInvalidationObserver(
                engine, planner, registry, evaluator, resolutionStore);
    }

    @Test
    void processesChangeAndReplansWhenInvalidated() throws InterruptedException {
        GoalDefinition parentDef = GoalDefinition.builder("goal-a")
                .outputs(List.of(new GoalOutput("endpoint")))
                .build();
        GoalDefinition childDef = GoalDefinition.builder("goal-b")
                .requires(List.of(GoalRequirement.named("goal-a",
                        List.of(new ConsumedOutput("endpoint", ImpactKind.DESTRUCTIVE)))))
                .build();
        GoalEdge edge = new GoalEdge("goal-a", "goal-b",
                GoalRequirement.named("goal-a",
                        List.of(new ConsumedOutput("endpoint", ImpactKind.DESTRUCTIVE))));
        ResolvedGoalGraph graph = new ResolvedGoalGraph(
                List.of(new ResolvedGoal(parentDef, false),
                        new ResolvedGoal(childDef, false)),
                List.of(edge));

        observer.registerTenant("tenant-1", "goal-a", graph);

        Resolution old = Resolution.of("provider-a", Map.of("endpoint", "old-url"));
        Resolution updated = Resolution.of("provider-a", Map.of("endpoint", "new-url"));
        ResolutionChanged event = new ResolutionChanged("goal-a", old, updated);

        observer.onResolutionChanged(event);

        assertThat(replanLatch.await(2, TimeUnit.SECONDS)).isTrue();
        assertThat(lastPlannedGraph.get()).isNotNull();
    }

    @Test
    void ignoresTenantWhoseGraphDoesNotContainGoal() throws InterruptedException {
        GoalDefinition def = GoalDefinition.builder("other-goal").build();
        ResolvedGoalGraph graph = new ResolvedGoalGraph(
                List.of(new ResolvedGoal(def, false)), List.of());

        observer.registerTenant("tenant-1", "other-goal", graph);

        Resolution old = Resolution.of("provider-a");
        Resolution updated = Resolution.of("provider-b");
        ResolutionChanged event = new ResolutionChanged("goal-a", old, updated);

        observer.onResolutionChanged(event);
        Thread.sleep(200);

        assertThat(lastPlannedGraph.get()).isNull();
    }

    @Test
    void deregisterTenantStopsProcessing() throws InterruptedException {
        GoalDefinition def = GoalDefinition.builder("goal-a").build();
        ResolvedGoalGraph graph = new ResolvedGoalGraph(
                List.of(new ResolvedGoal(def, false)), List.of());

        observer.registerTenant("tenant-1", "goal-a", graph);
        observer.deregisterTenant("tenant-1");

        Resolution old = Resolution.of("provider-a");
        Resolution updated = Resolution.of("provider-b");
        ResolutionChanged event = new ResolutionChanged("goal-a", old, updated);

        observer.onResolutionChanged(event);
        Thread.sleep(200);

        assertThat(lastPlannedGraph.get()).isNull();
    }

    @Test
    void shutdownCleansUpAllTenants() {
        GoalDefinition def = GoalDefinition.builder("goal-a").build();
        ResolvedGoalGraph graph = new ResolvedGoalGraph(
                List.of(new ResolvedGoal(def, false)), List.of());

        observer.registerTenant("tenant-1", "goal-a", graph);
        observer.registerTenant("tenant-2", "goal-a", graph);

        observer.shutdown();

        Resolution old = Resolution.of("provider-a");
        Resolution updated = Resolution.of("provider-b");
        ResolutionChanged event = new ResolutionChanged("goal-a", old, updated);

        observer.onResolutionChanged(event);
        assertThat(lastPlannedGraph.get()).isNull();
    }
}
