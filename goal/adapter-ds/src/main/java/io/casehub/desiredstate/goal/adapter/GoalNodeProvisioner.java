package io.casehub.desiredstate.goal.adapter;

import io.casehub.desiredstate.api.DeprovisionContext;
import io.casehub.desiredstate.api.DeprovisionResult;
import io.casehub.desiredstate.api.DesiredNode;
import io.casehub.desiredstate.api.NodeProvisioner;
import io.casehub.desiredstate.api.NodeType;
import io.casehub.desiredstate.api.ProvisionContext;
import io.casehub.desiredstate.api.ProvisionResult;
import io.casehub.yaml.core.resolver.VariableResolver;
import io.casehub.yaml.core.resolver.VariableSource;
import io.casehub.yaml.plugin.api.Result;
import io.casehub.yaml.step.catalog.ResolvedStep;
import io.casehub.yaml.step.eval.StepRunner;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.logging.Logger;

public class GoalNodeProvisioner implements NodeProvisioner {

    private static final Logger LOG = Logger.getLogger(GoalNodeProvisioner.class.getName());
    private static final RollbackStepCallback NOOP_CALLBACK = (nodeId, stepIndex, stepType, success, error, duration) -> {};

    private final StepRunner stepRunner;
    private final RollbackStepCallback rollbackStepCallback;

    public GoalNodeProvisioner(StepRunner stepRunner) {
        this(stepRunner, NOOP_CALLBACK);
    }

    public GoalNodeProvisioner(StepRunner stepRunner, RollbackStepCallback rollbackStepCallback) {
        this.stepRunner = stepRunner;
        this.rollbackStepCallback = rollbackStepCallback != null ? rollbackStepCallback : NOOP_CALLBACK;
    }

    @Override
    public Set<NodeType> handledTypes() {
        return Set.of(GoalNodeSpec.GOAL_NODE_TYPE);
    }

    @Override
    public ProvisionResult provision(DesiredNode node, ProvisionContext ctx) {
        GoalNodeSpec spec = (GoalNodeSpec) node.spec();
        List<ResolvedStep> steps = spec.goal().achieve();
        if (steps.isEmpty()) return new ProvisionResult.AlreadyConverged();

        ResolvedStep block = new ResolvedStep.BlockStep("achieve", steps, Map.of());
        Result result = stepRunner.run(block, new VariableResolver(Map.of(), Set.of()));
        return result.isSuccess()
                ? new ProvisionResult.Success()
                : new ProvisionResult.Failed(((Result.Failure) result).message());
    }

    @Override
    public DeprovisionResult deprovision(DesiredNode node, DeprovisionContext ctx) {
        GoalNodeSpec spec = (GoalNodeSpec) node.spec();
        List<ResolvedStep> rollback = spec.goal().rollback();
        if (rollback.isEmpty()) return new DeprovisionResult.Success();

        Map<String, Object> outputs = spec.resolvedOutputs();
        VariableSource varSource = name -> {
            Object val = outputs.get(name);
            return val != null ? val.toString() : null;
        };
        VariableResolver resolver = new VariableResolver(Map.of("var", varSource), Set.of());

        String firstError = null;
        for (int i = 0; i < rollback.size(); i++) {
            ResolvedStep step = rollback.get(i);
            String stepType = stepType(step);
            long startNanos = System.nanoTime();
            try {
                Result result = stepRunner.run(step, resolver);
                long durationMs = (System.nanoTime() - startNanos) / 1_000_000;
                if (result.isSuccess()) {
                    rollbackStepCallback.onStepCompleted(node.id().value(), i, stepType, true, null, durationMs);
                } else {
                    String error = ((Result.Failure) result).message();
                    rollbackStepCallback.onStepCompleted(node.id().value(), i, stepType, false, error, durationMs);
                    if (firstError == null) firstError = error;
                }
            } catch (Exception e) {
                long durationMs = (System.nanoTime() - startNanos) / 1_000_000;
                LOG.warning("Rollback step " + i + " failed for " + node.id() + ": " + e.getMessage());
                rollbackStepCallback.onStepCompleted(node.id().value(), i, stepType, false, e.getMessage(), durationMs);
                if (firstError == null) firstError = e.getMessage();
            }
        }

        if (firstError != null) {
            return new DeprovisionResult.Failed(firstError);
        }
        return new DeprovisionResult.Success();
    }

    private static String stepType(ResolvedStep step) {
        if (step instanceof ResolvedStep.PluginStep ps) {
            return ps.name() + ":" + ps.actionName();
        }
        return step.getClass().getSimpleName();
    }
}
