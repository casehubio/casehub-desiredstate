package io.casehub.desiredstate.goal.adapter;

@FunctionalInterface
public interface RollbackStepCallback {
    void onStepCompleted(String nodeId, int stepIndex, String stepType,
                         boolean success, String errorMessage, long durationMs);
}
