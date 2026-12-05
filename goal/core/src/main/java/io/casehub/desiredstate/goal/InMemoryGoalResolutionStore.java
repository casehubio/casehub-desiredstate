package io.casehub.desiredstate.goal;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

public class InMemoryGoalResolutionStore implements GoalResolutionStore {
    private final Map<String, Resolution> store = new ConcurrentHashMap<>();

    @Override
    public void store(String goalName, Resolution resolution) {
        store.put(goalName, resolution);
    }

    @Override
    public Optional<Resolution> resolve(String goalName) {
        return Optional.ofNullable(store.get(goalName));
    }

    @Override
    public void clear(String goalName) {
        store.remove(goalName);
    }

    @Override
    public Map<String, Resolution> all() {
        return Map.copyOf(store);
    }
}
