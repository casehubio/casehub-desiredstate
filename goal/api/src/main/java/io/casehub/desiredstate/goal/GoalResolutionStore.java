package io.casehub.desiredstate.goal;

import java.util.Map;
import java.util.Optional;

public interface GoalResolutionStore {
    void store(String goalName, Resolution resolution);
    Optional<Resolution> resolve(String goalName);
    void clear(String goalName);
    Map<String, Resolution> all();
}
