package io.casehub.desiredstate.goal;

@FunctionalInterface
public interface GoalStateEvaluator {
    boolean isSatisfied(GoalDefinition goal);
}
