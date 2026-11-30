package io.casehub.desiredstate.goal;

import java.util.Map;
import java.util.Objects;

public record AchieveAction(
        String stepType,
        Map<String, Object> params,
        String condition) {

    public AchieveAction {
        Objects.requireNonNull(stepType, "stepType must not be null");
        if (params == null) params = Map.of();
        params = Map.copyOf(params);
    }

    public static AchieveAction of(String stepType, Map<String, Object> params) {
        return new AchieveAction(stepType, params, null);
    }

    public static AchieveAction of(String stepType) {
        return new AchieveAction(stepType, Map.of(), null);
    }

    public static AchieveAction conditional(String condition, String stepType, Map<String, Object> params) {
        return new AchieveAction(stepType, params, condition);
    }
}
