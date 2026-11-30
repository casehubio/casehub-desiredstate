package io.casehub.desiredstate.goal;

import java.util.Objects;

public sealed interface GoalRequirement {

    record Named(String goalName) implements GoalRequirement {
        public Named {
            Objects.requireNonNull(goalName, "goalName must not be null");
        }
    }

    record Capability(String name, String sub) implements GoalRequirement {
        public Capability {
            Objects.requireNonNull(name, "capability name must not be null");
        }
    }

    static GoalRequirement named(String goalName) {
        return new Named(goalName);
    }

    static GoalRequirement capability(String name) {
        return new Capability(name, null);
    }

    static GoalRequirement capability(String name, String sub) {
        return new Capability(name, sub);
    }
}
