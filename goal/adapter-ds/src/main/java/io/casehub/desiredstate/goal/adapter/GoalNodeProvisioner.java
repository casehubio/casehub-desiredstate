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

    private final StepRunner stepRunner;

    public GoalNodeProvisioner(StepRunner stepRunner) {
        this.stepRunner = stepRunner;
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

        try {
            Map<String, Object> outputs = spec.resolvedOutputs();
            VariableSource varSource = name -> {
                Object val = outputs.get(name);
                return val != null ? val.toString() : null;
            };
            VariableResolver resolver = new VariableResolver(Map.of("var", varSource), Set.of());
            ResolvedStep block = new ResolvedStep.BlockStep("rollback", rollback, Map.of());
            Result result = stepRunner.run(block, resolver);
            if (!result.isSuccess()) {
                return new DeprovisionResult.Failed(((Result.Failure) result).message());
            }
        } catch (Exception e) {
            LOG.warning("Rollback failed for " + node.id() + ": " + e.getMessage());
            return new DeprovisionResult.Failed("Rollback failed for " + node.id() + ": " + e.getMessage());
        }
        return new DeprovisionResult.Success();
    }
}
