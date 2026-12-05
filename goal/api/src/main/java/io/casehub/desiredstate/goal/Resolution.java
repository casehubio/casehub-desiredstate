package io.casehub.desiredstate.goal;

import java.time.Instant;
import java.util.Objects;

public record Resolution(
        String selectedGoalName,
        Instant resolvedAt,
        String confirmedBy) {

    public Resolution {
        Objects.requireNonNull(selectedGoalName, "selectedGoalName must not be null");
        if (resolvedAt == null) resolvedAt = Instant.now();
    }

    public static Resolution of(String selectedGoalName) {
        return new Resolution(selectedGoalName, Instant.now(), null);
    }

    public static Resolution of(String selectedGoalName, String confirmedBy) {
        return new Resolution(selectedGoalName, Instant.now(), confirmedBy);
    }
}
