package io.casehub.desiredstate.goal.spring;

import io.casehub.desiredstate.goal.InMemoryGoalResolutionStore;
import io.casehub.desiredstate.goal.GoalResolutionStore;
import io.casehub.desiredstate.goal.Resolution;
import io.casehub.desiredstate.goal.ResolutionChanged;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class SpringResolutionChangeDecoratorTest {

    private GoalResolutionStore delegate;
    private List<ResolutionChanged> published;
    private SpringResolutionChangeDecorator decorator;

    @BeforeEach
    void setUp() {
        delegate = new InMemoryGoalResolutionStore();
        published = new ArrayList<>();
        decorator = new SpringResolutionChangeDecorator(delegate, published::add);
    }

    @Test
    void store_firesEventWhenResolutionChanges() {
        Resolution old = Resolution.of("goal-a");
        delegate.store("goal-a", old);

        Resolution updated = Resolution.of("goal-b");
        decorator.store("goal-a", updated);

        assertThat(published).hasSize(1);
        ResolutionChanged event = published.get(0);
        assertThat(event.goalName()).isEqualTo("goal-a");
        assertThat(event.oldResolution().selectedGoalName()).isEqualTo("goal-a");
        assertThat(event.newResolution().selectedGoalName()).isEqualTo("goal-b");
    }

    @Test
    void store_doesNotFireWhenResolutionUnchanged() {
        Resolution res = Resolution.of("goal-a");
        delegate.store("goal-a", res);

        decorator.store("goal-a", Resolution.of("goal-a"));

        assertThat(published).isEmpty();
    }

    @Test
    void store_doesNotFireOnFirstStore() {
        decorator.store("goal-a", Resolution.of("goal-a"));
        assertThat(published).isEmpty();
    }

    @Test
    void store_firesWhenOutputValuesChange() {
        delegate.store("goal-a", Resolution.of("goal-a", Map.of("key", "old")));

        decorator.store("goal-a", Resolution.of("goal-a", Map.of("key", "new")));

        assertThat(published).hasSize(1);
    }

    @Test
    void store_doesNotFireWhenOutputValuesIdentical() {
        delegate.store("goal-a", Resolution.of("goal-a", Map.of("key", "same")));

        decorator.store("goal-a", Resolution.of("goal-a", Map.of("key", "same")));

        assertThat(published).isEmpty();
    }

    @Test
    void suppressCascade_preventsEventsWithinBlock() {
        delegate.store("goal-a", Resolution.of("goal-a"));

        SpringResolutionChangeDecorator.suppressCascade(() ->
                decorator.store("goal-a", Resolution.of("goal-b")));

        assertThat(published).isEmpty();
    }

    @Test
    void suppressCascade_restoresAfterBlock() {
        delegate.store("goal-a", Resolution.of("goal-a"));

        SpringResolutionChangeDecorator.suppressCascade(() ->
                decorator.store("goal-a", Resolution.of("goal-b")));

        decorator.store("goal-a", Resolution.of("goal-c"));

        assertThat(published).hasSize(1);
        assertThat(published.get(0).newResolution().selectedGoalName()).isEqualTo("goal-c");
    }

    @Test
    void resolve_delegatesToUnderlyingStore() {
        delegate.store("goal-a", Resolution.of("goal-a"));
        assertThat(decorator.resolve("goal-a")).isPresent();
        assertThat(decorator.resolve("missing")).isEmpty();
    }

    @Test
    void clear_delegatesToUnderlyingStore() {
        delegate.store("goal-a", Resolution.of("goal-a"));
        decorator.clear("goal-a");
        assertThat(delegate.resolve("goal-a")).isEmpty();
    }

    @Test
    void all_delegatesToUnderlyingStore() {
        delegate.store("goal-a", Resolution.of("goal-a"));
        delegate.store("goal-b", Resolution.of("goal-b"));
        assertThat(decorator.all()).hasSize(2);
    }
}
