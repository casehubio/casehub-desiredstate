package io.casehub.desiredstate.goal;

import java.util.Objects;

public record ResolvedGoal(
        GoalDefinition definition,
        boolean alreadySatisfied) {

    public ResolvedGoal {
        Objects.requireNonNull(definition, "definition must not be null");
    }

    public String name() {
        return definition.name();
    }
}
