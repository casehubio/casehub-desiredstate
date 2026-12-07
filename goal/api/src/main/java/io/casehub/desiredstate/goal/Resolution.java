package io.casehub.desiredstate.goal;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;

public record Resolution(
        String selectedGoalName,
        Map<String, Object> outputValues,
        Instant resolvedAt,
        String confirmedBy) {

    public Resolution {
        Objects.requireNonNull(selectedGoalName, "selectedGoalName must not be null");
        if (outputValues == null) outputValues = Map.of();
        outputValues = Map.copyOf(outputValues);
        if (resolvedAt == null) resolvedAt = Instant.now();
    }

    public static Resolution of(String selectedGoalName) {
        return new Resolution(selectedGoalName, Map.of(), Instant.now(), null);
    }

    public static Resolution of(String selectedGoalName, String confirmedBy) {
        return new Resolution(selectedGoalName, Map.of(), Instant.now(), confirmedBy);
    }

    public static Resolution of(String selectedGoalName, Map<String, Object> outputValues) {
        return new Resolution(selectedGoalName, outputValues, Instant.now(), null);
    }
}
