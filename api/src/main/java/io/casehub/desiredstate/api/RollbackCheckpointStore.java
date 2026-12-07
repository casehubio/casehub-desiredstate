package io.casehub.desiredstate.api;

import java.util.Optional;

public interface RollbackCheckpointStore {

    void save(String tenancyId, RollbackCheckpoint checkpoint);

    Optional<RollbackCheckpoint> load(String tenancyId);

    void clear(String tenancyId);
}
