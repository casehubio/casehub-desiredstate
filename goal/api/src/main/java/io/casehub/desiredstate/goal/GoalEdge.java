package io.casehub.desiredstate.goal;

import java.util.List;
import java.util.Objects;

public record GoalEdge(String parent, String child, GoalRequirement requirement) {
    public GoalEdge {
        Objects.requireNonNull(parent, "parent must not be null");
        Objects.requireNonNull(child, "child must not be null");
        Objects.requireNonNull(requirement, "requirement must not be null");
    }

    public List<ConsumedOutput> consumes() {
        return switch (requirement) {
            case GoalRequirement.Named n -> n.consumes();
            case GoalRequirement.Capability c -> c.consumes();
            case GoalRequirement.Resource r -> r.consumes();
        };
    }

    public boolean causesCascade() {
        return !consumes().isEmpty()
               && consumes().stream().anyMatch(c -> c.impact() != ImpactKind.NONE);
    }
}
