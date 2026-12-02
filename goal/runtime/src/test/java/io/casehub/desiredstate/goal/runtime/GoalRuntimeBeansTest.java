package io.casehub.desiredstate.goal.runtime;

import io.casehub.desiredstate.goal.GoalRegistry;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

@QuarkusTest
class GoalRuntimeBeansTest {

    @Inject
    GoalRegistry goalRegistry;

    @Test
    void conditionFalseGoalExcludedFromRegistry() {
        assertThat(goalRegistry.resolve("always-on")).isPresent();
        assertThat(goalRegistry.resolve("never-on")).isEmpty();
    }
}
