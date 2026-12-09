package io.casehub.desiredstate.runtime;

import io.casehub.desiredstate.api.ActualStateAdapterRouter;
import io.casehub.desiredstate.api.CompilationResult;
import io.casehub.desiredstate.api.DesiredStateGraph;
import io.casehub.desiredstate.api.DesiredStateGraphFactory;
import io.casehub.ras.api.ActiveSituation;
import io.casehub.ras.api.SituationChangeEvent;
import io.casehub.ras.api.SituationContext;
import io.casehub.ras.api.SituationSource;

import java.util.List;
import java.util.Optional;
import java.util.logging.Logger;

public class SituationRecompilerDispatchCore {

    private static final Logger LOG = Logger.getLogger(SituationRecompilerDispatchCore.class.getName());

    private final SituationRecompilerEngine engine;
    private final LifecycleManager lifecycleManager;
    private final ReconciliationLoop reconciliationLoop;
    private final ActualStateAdapterRouter actualStateRouter;
    private final DesiredStateGraphFactory graphFactory;
    private final SituationSource situationSource;
    private final io.casehub.desiredstate.runtime.composition.CrossDomainCompositionEngine compositionEngine;

    public SituationRecompilerDispatchCore(
            SituationRecompilerEngine engine,
            LifecycleManager lifecycleManager,
            ReconciliationLoop reconciliationLoop,
            ActualStateAdapterRouter actualStateRouter,
            DesiredStateGraphFactory graphFactory,
            SituationSource situationSource) {
        this(engine, lifecycleManager, reconciliationLoop, actualStateRouter, graphFactory, situationSource, null);
    }

    public SituationRecompilerDispatchCore(
            SituationRecompilerEngine engine,
            LifecycleManager lifecycleManager,
            ReconciliationLoop reconciliationLoop,
            ActualStateAdapterRouter actualStateRouter,
            DesiredStateGraphFactory graphFactory,
            SituationSource situationSource,
            io.casehub.desiredstate.runtime.composition.CrossDomainCompositionEngine compositionEngine) {
        this.engine = engine;
        this.lifecycleManager = lifecycleManager;
        this.reconciliationLoop = reconciliationLoop;
        this.actualStateRouter = actualStateRouter;
        this.graphFactory = graphFactory;
        this.situationSource = situationSource;
        this.compositionEngine = compositionEngine;
    }

    public void handleColdStart() {
        for (String tenancyId : reconciliationLoop.tenantIds()) {
            var activeSituations = situationSource.activeSituations(tenancyId);
            if (activeSituations.isEmpty()) {
                continue;
            }
            DesiredStateGraph current = reconciliationLoop.getDesired(tenancyId);
            var actual = actualStateRouter.readActual(current, tenancyId);
            for (ActiveSituation situation : activeSituations) {
                Optional<CompilationResult> result;
                if (isComposedMode()) {
                    result = compositionEngine.handleReplan(tenancyId, actual, situation, graphFactory);
                } else {
                    result = engine.recompileImmediate(tenancyId, current, actual, situation, graphFactory);
                }
                if (result.isPresent()) {
                    applyResult(tenancyId, result);
                    current = reconciliationLoop.getDesired(tenancyId);
                    actual = actualStateRouter.readActual(current, tenancyId);
                }
            }
            LOG.info("Cold-start recovery: processed " + activeSituations.size()
                    + " active situation(s) for tenant " + tenancyId);
        }
    }

    public void handleSituationChange(SituationChangeEvent event) {
        String tenancyId = event.tenancyId();
        if (!reconciliationLoop.tenantIds().contains(tenancyId)) {
            return;
        }
        DesiredStateGraph currentGraph = reconciliationLoop.getDesired(tenancyId);
        var actual = actualStateRouter.readActual(currentGraph, tenancyId);

        switch (event.changeType()) {
            case TRIGGERED -> {
                ActiveSituation situation = toActiveSituation(event);
                Optional<CompilationResult> result;
                if (isComposedMode()) {
                    result = compositionEngine.handleReplan(tenancyId, actual, situation, graphFactory);
                } else {
                    result = engine.recompile(tenancyId, currentGraph, actual, situation, graphFactory);
                }
                applyResult(tenancyId, result);
            }
            case RESOLVED -> {
                Optional<CompilationResult> result;
                if (isComposedMode()) {
                    result = compositionEngine.handleResolved(tenancyId, event.situationId(), actual, graphFactory);
                } else {
                    result = engine.situationResolved(
                            tenancyId, event.situationId(), currentGraph, actual, graphFactory);
                }
                applyResult(tenancyId, result);
            }
            default -> { }
        }
    }

    private boolean isComposedMode() {
        return compositionEngine != null && compositionEngine.isActive();
    }

    private void applyResult(String tenancyId, Optional<CompilationResult> result) {
        if (result.isEmpty()) {
            return;
        }
        if (isComposedMode()) {
            DesiredStateGraph recomposed = compositionEngine.recompose(
                    tenancyId, compositionEngine.getTenantState(tenancyId));
            lifecycleManager.updateDesired(tenancyId, CompilationResult.single(recomposed));
        } else {
            lifecycleManager.updateDesired(tenancyId, result.get());
        }
        reconciliationLoop.requestReconciliation(tenancyId);
        LOG.fine(() -> "Situation recompilation applied for tenant " + tenancyId);
    }

    public void handleDrain(String tenancyId, List<SituationRecompilerEngine.QueuedSituation> queued) {
        if (!reconciliationLoop.tenantIds().contains(tenancyId)) {
            return;
        }
        for (var q : queued) {
            DesiredStateGraph currentGraph = reconciliationLoop.getDesired(tenancyId);
            var               actual       = actualStateRouter.readActual(currentGraph, tenancyId);

            switch (q) {
                case SituationRecompilerEngine.QueuedSituation.Recompile r -> {
                    Optional<CompilationResult> result;
                    if (isComposedMode()) {
                        result = compositionEngine.handleReplan(tenancyId, actual, r.situation(), r.factory());
                    } else {
                        result = engine.recompile(
                                tenancyId, currentGraph, actual, r.situation(), r.factory());
                    }
                    applyResult(tenancyId, result);
                }
                case SituationRecompilerEngine.QueuedSituation.Resolved r -> {
                    Optional<CompilationResult> result;
                    if (isComposedMode()) {
                        result = compositionEngine.handleResolved(tenancyId, r.situationId(), actual, r.factory());
                    } else {
                        result = engine.situationResolved(
                                tenancyId, r.situationId(), currentGraph, actual, r.factory());
                    }
                    applyResult(tenancyId, result);
                }
            }
        }
        LOG.info("Drained " + queued.size() + " queued situation(s) for tenant " + tenancyId);
    }


    static ActiveSituation toActiveSituation(SituationChangeEvent event) {
        SituationContext ctx = event.context();
        double confidence = ctx.detections().isEmpty() ? 0.5
                : ctx.detections().getLast().result().confidence();
        return new ActiveSituation(
                event.situationId(),
                event.correlationKey(),
                event.tenancyId(),
                confidence,
                event.metadata(),
                ctx.firstSignal(),
                ctx.lastSignal(),
                ctx.triggerCount());
    }
}
