package io.casehub.desiredstate.goal;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface GoalRegistry {
    void register(GoalDefinition goal);
    Optional<GoalDefinition> resolve(String name);
    List<GoalDefinition> findByCapability(String capability);
    Collection<GoalDefinition> all();
}
