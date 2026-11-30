package io.casehub.desiredstate.goal;

public interface GoalPlanner {
    ResolvedGoalGraph plan(String targetGoal, GoalRegistry registry, GoalStateEvaluator state);
}
