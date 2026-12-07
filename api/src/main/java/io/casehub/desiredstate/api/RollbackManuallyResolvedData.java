package io.casehub.desiredstate.api;

import java.time.Instant;

public record RollbackManuallyResolvedData(
        String tenancyId,
        String nodeId,
        RollbackResolution resolution,
        String resolvedBy,
        Instant timestamp) {
}
