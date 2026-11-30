package io.casehub.desiredstate.goal.playbook;

import java.util.List;
import java.util.Objects;

public record PreFlightSequence(List<PreFlightStep> steps) {

    public PreFlightSequence {
        Objects.requireNonNull(steps, "steps must not be null");
        steps = List.copyOf(steps);
    }

    public boolean isEmpty() {
        return steps.isEmpty();
    }

    public int size() {
        return steps.size();
    }

    public static PreFlightSequence empty() {
        return new PreFlightSequence(List.of());
    }
}
