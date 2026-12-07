package io.casehub.desiredstate.goal.spring;

import io.casehub.desiredstate.goal.GoalResolutionStore;
import io.casehub.desiredstate.goal.Resolution;
import io.casehub.desiredstate.goal.ResolutionChanged;

import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;

class SpringResolutionChangeDecorator implements GoalResolutionStore {

    private final GoalResolutionStore delegate;
    private final Consumer<ResolutionChanged> onChange;

    private static final ThreadLocal<Boolean> SUPPRESS = ThreadLocal.withInitial(() -> false);

    SpringResolutionChangeDecorator(GoalResolutionStore delegate, Consumer<ResolutionChanged> onChange) {
        this.delegate = delegate;
        this.onChange = onChange;
    }

    @Override
    public void store(String goalName, Resolution resolution) {
        Optional<Resolution> old = delegate.resolve(goalName);
        delegate.store(goalName, resolution);
        if (!SUPPRESS.get() && old.isPresent() && hasChanged(old.get(), resolution)) {
            onChange.accept(new ResolutionChanged(goalName, old.get(), resolution));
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
