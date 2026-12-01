package io.casehub.desiredstate.goal;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class InMemoryGoalRegistryTest {

    private InMemoryGoalRegistry registry;

    @BeforeEach
    void setUp() {
        registry = new InMemoryGoalRegistry();
    }

    @Test
    void registerAndResolve() {
        var goal = GoalDefinition.builder("install-db")
                .provides(Set.of("database"))
                .build();
        registry.register(goal);

        assertThat(registry.resolve("install-db")).isPresent()
                .hasValueSatisfying(g -> assertThat(g.name()).isEqualTo("install-db"));
    }

    @Test
    void resolveUnknownReturnsEmpty() {
        assertThat(registry.resolve("nonexistent")).isEmpty();
    }

    @Test
    void duplicateRegistrationThrows() {
        var goal = GoalDefinition.builder("db").build();
        registry.register(goal);

        assertThatThrownBy(() -> registry.register(goal))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void findByCapabilityReturnsMatchingGoals() {
        registry.register(GoalDefinition.builder("install-db")
                .provides(Set.of("database", "storage"))
                .build());
        registry.register(GoalDefinition.builder("install-cache")
                .provides(Set.of("cache", "storage"))
                .build());
        registry.register(GoalDefinition.builder("install-web")
                .provides(Set.of("http"))
                .build());

        var storageGoals = registry.findByCapability("storage");

        assertThat(storageGoals).hasSize(2)
                .extracting(GoalDefinition::name)
                .containsExactlyInAnyOrder("install-db", "install-cache");
    }

    @Test
    void findByCapabilitySortsByDescendingPriority() {
        registry.register(GoalDefinition.builder("low-priority")
                .provides(Set.of("storage"))
                .priority(1)
                .build());
        registry.register(GoalDefinition.builder("high-priority")
                .provides(Set.of("storage"))
                .priority(10)
                .build());

        var goals = registry.findByCapability("storage");

        assertThat(goals).extracting(GoalDefinition::name)
                .containsExactly("high-priority", "low-priority");
    }

    @Test
    void findByCapabilityReturnsEmptyForUnknown() {
        registry.register(GoalDefinition.builder("goal")
                .provides(Set.of("http"))
                .build());

        assertThat(registry.findByCapability("database")).isEmpty();
    }

    @Test
    void allReturnsAllRegistered() {
        registry.register(GoalDefinition.builder("a").build());
        registry.register(GoalDefinition.builder("b").build());
        registry.register(GoalDefinition.builder("c").build());

        assertThat(registry.all()).hasSize(3);
    }

    @Test
    void allReturnsEmptyWhenNoneRegistered() {
        assertThat(registry.all()).isEmpty();
    }
}
