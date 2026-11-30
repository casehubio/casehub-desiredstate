package io.casehub.desiredstate.plugin.runtime.primitives;

import io.casehub.yaml.core.condition.ConditionEvaluator;
import io.casehub.yaml.core.resolver.VariableResolver;
import io.casehub.yaml.plugin.api.Execute;
import io.casehub.yaml.plugin.api.Optional;
import io.casehub.yaml.plugin.api.Plugin;
import io.casehub.yaml.plugin.api.Result;

import java.util.Map;
import java.util.Set;

@Plugin(value = "compare-state", capability = "desired-state",
        description = "Evaluate conditions to determine node status")
public record CompareStatePlugin(
        @Optional String absentWhen,
        @Optional String driftedWhen,
        @Optional String presentWhen) {

    @Execute
    public Result run(ConditionEvaluator conditionEvaluator) {
        var passthrough = new VariableResolver(Map.of(), Set.of());
        if (absentWhen != null && conditionEvaluator.evaluate(absentWhen, passthrough, "compare-state")) {
            return Result.of(Map.of("nodeStatus", "ABSENT"));
        }
        if (driftedWhen != null && conditionEvaluator.evaluate(driftedWhen, passthrough, "compare-state")) {
            return Result.of(Map.of("nodeStatus", "DRIFTED"));
        }
        if (presentWhen != null && conditionEvaluator.evaluate(presentWhen, passthrough, "compare-state")) {
            return Result.of(Map.of("nodeStatus", "PRESENT"));
        }
        return Result.of(Map.of("nodeStatus", "UNKNOWN"));
    }
}
