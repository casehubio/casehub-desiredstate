package io.casehub.desiredstate.goal;

import java.util.Objects;

public record GoalOutput(String name) {
    public GoalOutput {
        Objects.requireNonNull(name, "output name must not be null");
    }
}
