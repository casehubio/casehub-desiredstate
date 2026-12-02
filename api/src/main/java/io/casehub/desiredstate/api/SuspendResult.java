package io.casehub.desiredstate.api;

public sealed interface SuspendResult {
    record Success(java.util.Map<String, Object> executionMetadata) implements SuspendResult {
        public Success() {this(java.util.Map.of());}

        public Success   {executionMetadata = executionMetadata != null ? java.util.Map.copyOf(executionMetadata) : java.util.Map.of();}
    }

    record Failed(String reason) implements SuspendResult {}

    record PendingApproval(NodeId nodeId, String planReference) implements SuspendResult {}
}
