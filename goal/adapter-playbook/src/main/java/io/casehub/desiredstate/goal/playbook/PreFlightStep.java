package io.casehub.desiredstate.goal.playbook;

import java.util.Map;
import java.util.Objects;

public record PreFlightStep(
        String goalName,
        String stepType,
        Map<String, Object> params,
        String condition,
        FailureHandler failureHandler) {

    public record FailureHandler(String stepType, Map<String, Object> params) {
        public FailureHandler {
            Objects.requireNonNull(stepType, "stepType must not be null");
            if (params == null) params = Map.of();
            params = Map.copyOf(params);
        }
    }

    public PreFlightStep {
        Objects.requireNonNull(goalName, "goalName must not be null");
        Objects.requireNonNull(stepType, "stepType must not be null");
        if (params == null) params = Map.of();
        params = Map.copyOf(params);
    }

    public PreFlightStep(String goalName, String stepType,
                         Map<String, Object> params, String condition) {
        this(goalName, stepType, params, condition, null);
    }
}
