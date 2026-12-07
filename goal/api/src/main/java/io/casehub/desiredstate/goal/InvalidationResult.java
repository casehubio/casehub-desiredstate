package io.casehub.desiredstate.goal;

import java.util.Set;

public record InvalidationResult(Set<String> invalidatedGoals, boolean abortedToFullReplan) {
    public boolean hasInvalidations() {
        return !invalidatedGoals.isEmpty();
    }
}
