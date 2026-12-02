package io.casehub.desiredstate.api;

public sealed interface DeprovisionResult {
    record Success(java.util.Map<String, Object> executionMetadata) implements DeprovisionResult {
        public Success() {this(java.util.Map.of());}

        public Success   {executionMetadata = executionMetadata != null ? java.util.Map.copyOf(executionMetadata) : java.util.Map.of();}
    }

    record Failed(String reason) implements DeprovisionResult {}

    record PendingApproval(NodeId nodeId, String planReference) implements DeprovisionResult {}
}
