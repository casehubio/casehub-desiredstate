package io.casehub.desiredstate.goal;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

public class GoalInvalidationCheckRegistry {
    private final Map<String, GoalInvalidationCheck> perGoal;

    public GoalInvalidationCheckRegistry(Collection<GoalInvalidationCheck> checks) {
        Map<String, GoalInvalidationCheck> table = new HashMap<>();
        for (GoalInvalidationCheck check : checks) {
            for (String goal : check.handledGoals()) {
                table.put(goal, check);
            }
        }
        this.perGoal = Map.copyOf(table);
    }

    public boolean isInvalidated(String goalName, Set<String> changedOutputs,
                                  Map<String, Object> oldValues,
                                  Map<String, Object> newValues) {
        GoalInvalidationCheck check = perGoal.get(goalName);
        if (check == null) return true;
        return check.isInvalidated(goalName, changedOutputs, oldValues, newValues);
    }
}
