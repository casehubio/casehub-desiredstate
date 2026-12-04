package io.casehub.desiredstate.goal;

import java.util.List;
import java.util.Objects;

public record ResolutionCandidate(
        GoalDefinition goal,
        boolean available,
        List<String> unmetRequires) {

    public ResolutionCandidate {
        Objects.requireNonNull(goal, "goal must not be null");
        if (unmetRequires == null) { unmetRequires = List.of(); }
        unmetRequires = List.copyOf(unmetRequires);
    }
}
