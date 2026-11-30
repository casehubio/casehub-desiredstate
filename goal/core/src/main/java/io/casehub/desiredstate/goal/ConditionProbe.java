package io.casehub.desiredstate.goal;

import java.util.Map;
import java.util.Objects;

public record ConditionProbe(
        String stepType,
        Map<String, Object> params) {

    public ConditionProbe {
        Objects.requireNonNull(stepType, "stepType must not be null");
        if (params == null) params = Map.of();
        params = Map.copyOf(params);
    }

    public static ConditionProbe of(String stepType, Map<String, Object> params) {
        return new ConditionProbe(stepType, params);
    }

    public static ConditionProbe of(String stepType) {
        return new ConditionProbe(stepType, Map.of());
    }
}
