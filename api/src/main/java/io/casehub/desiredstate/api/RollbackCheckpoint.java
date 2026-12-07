package io.casehub.desiredstate.api;

import java.time.Instant;

public record RollbackCheckpoint(
        String rollbackId,
        long fromVersion,
        long toVersion,
        String initiatedBy,
        Instant startedAt) {
}
