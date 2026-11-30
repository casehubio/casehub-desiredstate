package io.casehub.desiredstate.goal.probe;

import io.casehub.desiredstate.goal.ConditionProbe;
import io.casehub.desiredstate.goal.GoalDefinition;
import io.casehub.desiredstate.goal.GoalStateEvaluator;
import io.casehub.yaml.plugin.api.Definition;
import io.casehub.yaml.plugin.api.PluginRegistry;
import io.casehub.yaml.plugin.api.Result;
import io.casehub.yaml.plugin.api.ServiceRegistry;

import java.util.List;
import java.util.Optional;

public class ConditionProbeEvaluator implements GoalStateEvaluator {

    private final PluginRegistry pluginRegistry;
    private final ServiceRegistry serviceRegistry;

    public ConditionProbeEvaluator(PluginRegistry pluginRegistry, ServiceRegistry serviceRegistry) {
        this.pluginRegistry = pluginRegistry;
        this.serviceRegistry = serviceRegistry;
    }

    @Override
    public boolean isSatisfied(GoalDefinition goal) {
        List<ConditionProbe> probes = goal.satisfiedWhen();
        if (probes.isEmpty()) {
            return false;
        }
        for (ConditionProbe probe : probes) {
            if (!evaluateProbe(probe)) {
                return false;
            }
        }
        return true;
    }

    private boolean evaluateProbe(ConditionProbe probe) {
        Optional<Definition> definition = pluginRegistry.resolve(probe.stepType());
        if (definition.isEmpty()) {
            return false;
        }
        try {
            Result result = definition.get().action().execute(probe.params(), serviceRegistry);
            return result.isSuccess();
        } catch (Exception e) {
            return false;
        }
    }
}
