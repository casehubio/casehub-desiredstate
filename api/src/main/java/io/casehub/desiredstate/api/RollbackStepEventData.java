package io.casehub.desiredstate.api;

public record RollbackStepEventData(
    String tenancyId,
    String nodeId,
    String rollbackId,
    int stepIndex,
    String stepType,
    boolean success,
    String errorMessage,
    long durationMs
) {}
