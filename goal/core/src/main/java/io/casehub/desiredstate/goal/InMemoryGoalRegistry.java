package io.casehub.desiredstate.goal;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

public class InMemoryGoalRegistry implements GoalRegistry {

    private final ConcurrentHashMap<String, GoalDefinition> goals = new ConcurrentHashMap<>();

    @Override
    public void register(GoalDefinition goal) {
        GoalDefinition existing = goals.putIfAbsent(goal.name(), goal);
        if (existing != null) {
            throw new IllegalArgumentException(
                    "Duplicate goal name '" + goal.name() + "': already registered");
        }
    }

    @Override
    public Optional<GoalDefinition> resolve(String name) {
        return Optional.ofNullable(goals.get(name));
    }

    @Override
    public List<GoalDefinition> findByCapability(String capability) {
        return goals.values().stream()
                .filter(g -> g.provides().contains(capability))
                .sorted((a, b) -> Integer.compare(b.priority(), a.priority()))
                .toList();
    }

    @Override
    public Collection<GoalDefinition> all() {
        return List.copyOf(goals.values());
    }
}
