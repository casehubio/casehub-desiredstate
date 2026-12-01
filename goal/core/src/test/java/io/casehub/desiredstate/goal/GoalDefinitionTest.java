package io.casehub.desiredstate.goal;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class GoalDefinitionTest {

    @Test
    void builderCreatesDefinitionWithRequiredFields() {
        var goal = GoalDefinition.builder("install-db")
                .description("Install the database")
                .provides(Set.of("database"))
                .build();

        assertThat(goal.name()).isEqualTo("install-db");
        assertThat(goal.description()).isEqualTo("Install the database");
        assertThat(goal.provides()).containsExactly("database");
    }

    @Test
    void nullNameThrows() {
        assertThatThrownBy(() -> GoalDefinition.builder(null).build())
                .isInstanceOf(NullPointerException.class);
    }

    @Test
    void nullCollectionsDefaultToEmpty() {
        var goal = GoalDefinition.builder("empty-goal").build();

        assertThat(goal.provides()).isEmpty();
        assertThat(goal.requires()).isEmpty();
        assertThat(goal.satisfiedWhen()).isEmpty();
        assertThat(goal.achieve()).isEmpty();
        assertThat(goal.metadata()).isEmpty();
    }

    @Test
    void defensiveCopyOfProvides() {
        var provides = new java.util.HashSet<>(Set.of("a", "b"));
        var goal = GoalDefinition.builder("goal")
                .provides(provides)
                .build();
        provides.add("c");

        assertThat(goal.provides()).containsExactlyInAnyOrder("a", "b");
    }

    @Test
    void defensiveCopyOfRequires() {
        var requires = new java.util.ArrayList<>(List.of(GoalRequirement.named("dep")));
        var goal = GoalDefinition.builder("goal")
                .requires(requires)
                .build();
        requires.add(GoalRequirement.named("extra"));

        assertThat(goal.requires()).hasSize(1);
    }

    @Test
    void defensiveCopyOfMetadata() {
        var metadata = new java.util.HashMap<>(Map.of("cost", (Object) 10));
        var goal = GoalDefinition.builder("goal")
                .metadata(metadata)
                .build();
        metadata.put("extra", "value");

        assertThat(goal.metadata()).containsOnlyKeys("cost");
    }

    @Test
    void priorityDefaultsToZero() {
        var goal = GoalDefinition.builder("goal").build();

        assertThat(goal.priority()).isZero();
    }

    @Test
    void builderSetsAllFields() {
        var goal = GoalDefinition.builder("full-goal")
                .description("Full")
                .provides(Set.of("cap-a"))
                .requires(List.of(GoalRequirement.named("dep")))
                .metadata(Map.of("cost", 5))
                .priority(10)
                .forEach("servers")
                .build();

        assertThat(goal.name()).isEqualTo("full-goal");
        assertThat(goal.provides()).containsExactly("cap-a");
        assertThat(goal.requires()).hasSize(1);
        assertThat(goal.metadata()).containsEntry("cost", 5);
        assertThat(goal.priority()).isEqualTo(10);
        assertThat(goal.hasForEach()).isTrue();
        assertThat(goal.forEach()).isEqualTo("servers");
    }

    @Test
    void hasForEachFalseWhenNull() {
        var goal = GoalDefinition.builder("goal").build();

        assertThat(goal.hasForEach()).isFalse();
    }

    @Test
    void hasForEachFalseWhenBlank() {
        var goal = GoalDefinition.builder("goal").forEach("  ").build();

        assertThat(goal.hasForEach()).isFalse();
    }
}
