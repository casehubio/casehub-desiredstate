package io.casehub.desiredstate.goal;

import java.util.Map;
import java.util.Set;

public interface GoalInvalidationCheck {
    boolean isInvalidated(String goalName,
                          Set<String> changedOutputs,
                          Map<String, Object> oldValues,
                          Map<String, Object> newValues);

    Set<String> handledGoals();
}
