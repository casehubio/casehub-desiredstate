package io.casehub.desiredstate.goal.adapter;

import io.casehub.desiredstate.api.NodeType;
import io.casehub.desiredstate.api.NodeSpec;
import io.casehub.desiredstate.goal.GoalDefinition;

import java.util.Objects;

public record GoalNodeSpec(GoalDefinition goal) implements NodeSpec {

    public static final NodeType GOAL_NODE_TYPE = NodeType.of("goal");

    public GoalNodeSpec {
        Objects.requireNonNull(goal, "goal must not be null");
    }

    @Override
    public NodeType nodeType() {
        return GOAL_NODE_TYPE;
    }
}
