package io.casehub.desiredstate.api;

public sealed interface ProvisionResult {
    record Success(java.util.Map<String, Object> executionMetadata) implements ProvisionResult {
        public Success() {this(java.util.Map.of());}

        public Success   {executionMetadata = executionMetadata != null ? java.util.Map.copyOf(executionMetadata) : java.util.Map.of();}
    }

    record AlreadyConverged() implements ProvisionResult {}

    record Failed(String reason) implements ProvisionResult {}

    record PendingApproval(NodeId nodeId, String planReference) implements ProvisionResult {}
}
