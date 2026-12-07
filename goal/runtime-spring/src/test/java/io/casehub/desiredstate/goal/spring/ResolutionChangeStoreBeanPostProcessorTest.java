package io.casehub.desiredstate.goal.spring;

import io.casehub.desiredstate.goal.GoalResolutionStore;
import io.casehub.desiredstate.goal.InMemoryGoalResolutionStore;
import io.casehub.desiredstate.goal.Resolution;
import io.casehub.desiredstate.goal.ResolutionChanged;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ResolutionChangeStoreBeanPostProcessorTest {

    @Test
    void wrapsGoalResolutionStoreBean() {
        List<Object> events = new ArrayList<>();
        ApplicationEventPublisher publisher = events::add;
        var processor = new ResolutionChangeStoreBeanPostProcessor(publisher);

        GoalResolutionStore original = new InMemoryGoalResolutionStore();
        Object result = processor.postProcessAfterInitialization(original, "goalResolutionStore");

        assertThat(result).isInstanceOf(SpringResolutionChangeDecorator.class);
    }

    @Test
    void doesNotWrapNonGoalResolutionStoreBeans() {
        List<Object> events = new ArrayList<>();
        ApplicationEventPublisher publisher = events::add;
        var processor = new ResolutionChangeStoreBeanPostProcessor(publisher);

        String unrelated = "not a store";
        Object result = processor.postProcessAfterInitialization(unrelated, "someBean");

        assertThat(result).isSameAs(unrelated);
    }

    @Test
    void wrappedStorePublishesEventsViaApplicationEventPublisher() {
        List<Object> events = new ArrayList<>();
        ApplicationEventPublisher publisher = events::add;
        var processor = new ResolutionChangeStoreBeanPostProcessor(publisher);

        GoalResolutionStore original = new InMemoryGoalResolutionStore();
        original.store("goal-a", Resolution.of("goal-a"));

        GoalResolutionStore wrapped = (GoalResolutionStore)
                processor.postProcessAfterInitialization(original, "goalResolutionStore");
        wrapped.store("goal-a", Resolution.of("goal-b"));

        assertThat(events).hasSize(1);
        assertThat(events.get(0)).isInstanceOf(ResolutionChanged.class);
    }

    @Test
    void doesNotDoubleWrapIfAlreadyDecorated() {
        List<Object> events = new ArrayList<>();
        ApplicationEventPublisher publisher = events::add;
        var processor = new ResolutionChangeStoreBeanPostProcessor(publisher);

        GoalResolutionStore original = new InMemoryGoalResolutionStore();
        Object first = processor.postProcessAfterInitialization(original, "goalResolutionStore");
        Object second = processor.postProcessAfterInitialization(first, "goalResolutionStore");

        assertThat(second).isSameAs(first);
    }
}
