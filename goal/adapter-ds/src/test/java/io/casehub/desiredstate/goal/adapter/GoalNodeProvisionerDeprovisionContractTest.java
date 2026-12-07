package io.casehub.desiredstate.goal.adapter;

import io.casehub.desiredstate.api.DesiredNode;
import io.casehub.desiredstate.api.DesiredStateGraph;
import io.casehub.desiredstate.api.HumanGating;
import io.casehub.desiredstate.api.NodeId;
import io.casehub.desiredstate.api.NodeProvisioner;
import io.casehub.desiredstate.goal.GoalDefinition;
import io.casehub.desiredstate.runtime.DefaultDesiredStateGraphFactory;
import io.casehub.desiredstate.testing.DeprovisionContractTest;
import io.casehub.yaml.plugin.api.Result;
import io.casehub.yaml.step.catalog.ResolvedStep;

import java.util.List;
import java.util.Map;

class GoalNodeProvisionerDeprovisionContractTest extends DeprovisionContractTest {

    @Override
    protected NodeProvisioner createProvisioner() {
        return new GoalNodeProvisioner((step, resolver) -> Result.of(Map.of()));
    }

    @Override
    protected DesiredNode sampleNode() {
        ResolvedStep step = new ResolvedStep.PluginStep(
                "shell", "run", Map.of("command", "echo cleanup"), Map.of());
        GoalDefinition def = GoalDefinition.builder("goal-a")
                .rollback(List.of(step))
                .build();
        GoalNodeSpec spec = new GoalNodeSpec(def, Map.of("key", "value"));
        return new DesiredNode(NodeId.of("goal-a"), spec, HumanGating.NONE);
    }

    @Override
    protected DesiredStateGraph sampleGraph() {
        return new DefaultDesiredStateGraphFactory().empty();
    }

    @Override
    protected String sampleTenancyId() {
        return "test-tenant";
    }
}
