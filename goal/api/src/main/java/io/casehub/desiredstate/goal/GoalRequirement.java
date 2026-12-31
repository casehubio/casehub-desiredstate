package io.casehub.desiredstate.goal;

import java.util.List;
import java.util.Objects;

public sealed interface GoalRequirement {

    record Named(String goalName, List<ConsumedOutput> consumes) implements GoalRequirement {
        public Named {
            Objects.requireNonNull(goalName, "goalName must not be null");
            if (consumes == null) consumes = List.of();
            consumes = List.copyOf(consumes);
        }
    }

    record Capability(String name, String sub, List<ConsumedOutput> consumes) implements GoalRequirement {
        public Capability {
            Objects.requireNonNull(name, "capability name must not be null");
            if (consumes == null) consumes = List.of();
            consumes = List.copyOf(consumes);
        }
    }

    record Resource(String resourceType, List<ConsumedOutput> consumes) implements GoalRequirement {
        public Resource {
            Objects.requireNonNull(resourceType, "resourceType must not be null");
            if (consumes == null) consumes = List.of();
            consumes = List.copyOf(consumes);
        }
    }

    static GoalRequirement named(String goalName) {
        return new Named(goalName, List.of());
    }

    static GoalRequirement named(String goalName, List<ConsumedOutput> consumes) {
        return new Named(goalName, consumes);
    }

    static GoalRequirement capability(String name) {
        return new Capability(name, null, List.of());
    }

    static GoalRequirement capability(String name, String sub) {
        return new Capability(name, sub, List.of());
    }

    static GoalRequirement capability(String name, String sub, List<ConsumedOutput> consumes) {
        return new Capability(name, sub, consumes);
    }

    static GoalRequirement resource(String resourceType) {
        return new Resource(resourceType, List.of());
    }

    static GoalRequirement resource(String resourceType, List<ConsumedOutput> consumes) {
        return new Resource(resourceType, consumes);
    }

}
