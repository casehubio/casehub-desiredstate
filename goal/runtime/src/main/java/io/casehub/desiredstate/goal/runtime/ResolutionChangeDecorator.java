package io.casehub.desiredstate.goal.runtime;

import io.casehub.desiredstate.goal.GoalResolutionStore;
import io.casehub.desiredstate.goal.Resolution;
import io.casehub.desiredstate.goal.ResolutionChanged;
import jakarta.annotation.Priority;
import jakarta.decorator.Decorator;
import jakarta.decorator.Delegate;
import jakarta.enterprise.event.Event;
import jakarta.inject.Inject;
import jakarta.interceptor.Interceptor;

import java.util.Map;
import java.util.Optional;

@Decorator
@Priority(Interceptor.Priority.APPLICATION)
public class ResolutionChangeDecorator implements GoalResolutionStore {

    @Inject @Delegate
    private GoalResolutionStore delegate;

    @Inject
    private Event<ResolutionChanged> event;

    private static final ThreadLocal<Boolean> SUPPRESS = ThreadLocal.withInitial(() -> false);

    @Override
    public void store(String goalName, Resolution resolution) {
        Optional<Resolution> old = delegate.resolve(goalName);
        delegate.store(goalName, resolution);
        if (!SUPPRESS.get() && old.isPresent() && hasChanged(old.get(), resolution)) {
            event.fire(new ResolutionChanged(goalName, old.get(), resolution));
        }
    }

    @Override
    public Optional<Resolution> resolve(String goalName) {
        return delegate.resolve(goalName);
    }

    @Override
    public void clear(String goalName) {
        delegate.clear(goalName);
    }

    @Override
    public Map<String, Resolution> all() {
        return delegate.all();
    }

    public static void suppressCascade(Runnable bulkOperation) {
        SUPPRESS.set(true);
        try {
            bulkOperation.run();
        } finally {
            SUPPRESS.set(false);
        }
    }

    private static boolean hasChanged(Resolution old, Resolution current) {
        if (!old.selectedGoalName().equals(current.selectedGoalName())) return true;
        if (old.outputValues().isEmpty()) return false;
        return !old.outputValues().equals(current.outputValues());
    }
}
