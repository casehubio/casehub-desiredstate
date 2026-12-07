package io.casehub.desiredstate.goal;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class GoalInvalidationCheckRegistryTest {

    @Test
    void noCheckRegisteredReturnsTrue() {
        var registry = new GoalInvalidationCheckRegistry(List.of());
        assertTrue(registry.isInvalidated("goal-a", Set.of("port"), Map.of(), Map.of()));
    }

    @Test
    void registeredCheckIsConsulted() {
        GoalInvalidationCheck alwaysValid = new GoalInvalidationCheck() {
            @Override
            public boolean isInvalidated(String goalName, Set<String> changedOutputs,
                                          Map<String, Object> oldValues, Map<String, Object> newValues) {
                return false;
            }
            @Override
            public Set<String> handledGoals() { return Set.of("goal-a"); }
        };
        var registry = new GoalInvalidationCheckRegistry(List.of(alwaysValid));
        assertFalse(registry.isInvalidated("goal-a", Set.of("port"), Map.of(), Map.of()));
    }

    @Test
    void unhandledGoalReturnsTrue() {
        GoalInvalidationCheck handler = new GoalInvalidationCheck() {
            @Override
            public boolean isInvalidated(String goalName, Set<String> changedOutputs,
                                          Map<String, Object> oldValues, Map<String, Object> newValues) {
                return false;
            }
            @Override
            public Set<String> handledGoals() { return Set.of("other-goal"); }
        };
        var registry = new GoalInvalidationCheckRegistry(List.of(handler));
        assertTrue(registry.isInvalidated("goal-a", Set.of("port"), Map.of(), Map.of()));
    }
}
