package io.casehub.desiredstate.goal.adapter;

import io.casehub.desiredstate.api.NodeType;
import io.casehub.desiredstate.api.NodeSpec;
import io.casehub.desiredstate.goal.GoalDefinition;

import java.util.Map;
import java.util.Objects;

public record GoalNodeSpec(GoalDefinition goal,
                            Map<String, Object> resolvedOutputs) implements NodeSpec {

    public static final NodeType GOAL_NODE_TYPE = NodeType.of("goal");

    public GoalNodeSpec {
        Objects.requireNonNull(goal, "goal must not be null");
        if (resolvedOutputs == null) resolvedOutputs = Map.of();
        resolvedOutputs = Map.copyOf(resolvedOutputs);
    }

    public GoalNodeSpec(GoalDefinition goal) {
        this(goal, Map.of());
    }

    @Override
    public NodeType nodeType() {
        return GOAL_NODE_TYPE;
    }
}
