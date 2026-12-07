package io.casehub.desiredstate.goal.spring;

import io.casehub.desiredstate.goal.GoalInvalidationEngine;
import io.casehub.desiredstate.goal.GoalPlanner;
import io.casehub.desiredstate.goal.GoalRegistry;
import io.casehub.desiredstate.goal.GoalResolutionStore;
import io.casehub.desiredstate.goal.GoalStateEvaluator;
import io.casehub.desiredstate.goal.InvalidationResult;
import io.casehub.desiredstate.goal.ResolutionChanged;
import io.casehub.desiredstate.goal.ResolvedGoal;
import io.casehub.desiredstate.goal.ResolvedGoalGraph;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.context.event.EventListener;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

class SpringGoalInvalidationObserver implements DisposableBean {

    private final GoalInvalidationEngine engine;
    private final GoalPlanner resolver;
    private final GoalRegistry registry;
    private final GoalStateEvaluator stateEvaluator;
    private final GoalResolutionStore resolutionStore;

    private final ConcurrentHashMap<String, TenantCascadeContext> tenants = new ConcurrentHashMap<>();

    SpringGoalInvalidationObserver(GoalInvalidationEngine engine,
                                    GoalPlanner resolver,
                                    GoalRegistry registry,
                                    GoalStateEvaluator stateEvaluator,
                                    GoalResolutionStore resolutionStore) {
        this.engine = engine;
        this.resolver = resolver;
        this.registry = registry;
        this.stateEvaluator = stateEvaluator;
        this.resolutionStore = resolutionStore;
    }

    public void registerTenant(String tenancyId, String targetGoal, ResolvedGoalGraph graph) {
        tenants.put(tenancyId, new TenantCascadeContext(tenancyId, targetGoal, graph,
                Executors.newSingleThreadExecutor()));
    }

    public void deregisterTenant(String tenancyId) {
        TenantCascadeContext ctx = tenants.remove(tenancyId);
        if (ctx != null) ctx.executor().shutdown();
    }

    @Override
    public void destroy() {
        shutdown();
    }

    void shutdown() {
        for (TenantCascadeContext ctx : tenants.values()) {
            ctx.executor().shutdown();
        }
        tenants.clear();
    }

    @EventListener
    public void onResolutionChanged(ResolutionChanged event) {
        for (TenantCascadeContext ctx : tenants.values()) {
            if (ctx.lastGraph().findGoal(event.goalName()) != null) {
                ctx.executor().submit(() -> processChange(ctx, event));
            }
        }
    }

    private void processChange(TenantCascadeContext ctx, ResolutionChanged event) {
        InvalidationResult result = engine.invalidate(
                event.goalName(), event.oldResolution(), event.newResolution(), ctx.lastGraph());

        if (!result.hasInvalidations()) return;

        SpringResolutionChangeDecorator.suppressCascade(() -> {
            if (result.abortedToFullReplan()) {
                for (ResolvedGoal goal : ctx.lastGraph().goals()) {
                    resolutionStore.clear(goal.name());
                }
            } else {
                for (String goalName : result.invalidatedGoals()) {
                    resolutionStore.clear(goalName);
                }
            }

            ResolvedGoalGraph newGraph = resolver.plan(ctx.targetGoal(), registry, stateEvaluator);
            ctx.updateGraph(newGraph);
        });
    }

    private static class TenantCascadeContext {
        private final String tenancyId;
        private final String targetGoal;
        private volatile ResolvedGoalGraph lastGraph;
        private final ExecutorService executor;

        TenantCascadeContext(String tenancyId, String targetGoal,
                              ResolvedGoalGraph graph, ExecutorService executor) {
            this.tenancyId = tenancyId;
            this.targetGoal = targetGoal;
            this.lastGraph = graph;
            this.executor = executor;
        }

        String tenancyId() { return tenancyId; }
        String targetGoal() { return targetGoal; }
        ResolvedGoalGraph lastGraph() { return lastGraph; }
        ExecutorService executor() { return executor; }
        void updateGraph(ResolvedGoalGraph graph) { this.lastGraph = graph; }
    }
}
