package io.casehub.desiredstate.api;

import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

public class InMemoryRollbackCheckpointStore implements RollbackCheckpointStore {

    private final ConcurrentHashMap<String, RollbackCheckpoint> checkpoints = new ConcurrentHashMap<>();

    @Override
    public void save(String tenancyId, RollbackCheckpoint checkpoint) {
        checkpoints.put(tenancyId, checkpoint);
    }

    @Override
    public Optional<RollbackCheckpoint> load(String tenancyId) {
        return Optional.ofNullable(checkpoints.get(tenancyId));
    }

    @Override
    public void clear(String tenancyId) {
        checkpoints.remove(tenancyId);
    }
}
