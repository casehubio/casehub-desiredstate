package io.casehub.desiredstate.api;

public sealed interface ResumeResult {
    record Success(java.util.Map<String, Object> executionMetadata) implements ResumeResult {
        public Success() {this(java.util.Map.of());}

        public Success   {executionMetadata = executionMetadata != null ? java.util.Map.copyOf(executionMetadata) : java.util.Map.of();}
    }

    record Failed(String reason) implements ResumeResult {}

    record PendingApproval(NodeId nodeId, String planReference) implements ResumeResult {}
}
