package io.casehub.desiredstate.api;

public sealed interface StepOutcome {
    record Succeeded(java.util.Map<String, Object> executionMetadata) implements StepOutcome {
        public Succeeded() { this(java.util.Map.of()); }
        public Succeeded { executionMetadata = executionMetadata != null ? java.util.Map.copyOf(executionMetadata) : java.util.Map.of(); }
    }

    record AlreadyConverged() implements StepOutcome {}


    record Failed(String reason) implements StepOutcome {
        public Failed {java.util.Objects.requireNonNull(reason, "StepOutcome.Failed.reason must not be null");}
    }

    record Skipped(String reason) implements StepOutcome {
        public Skipped {java.util.Objects.requireNonNull(reason, "StepOutcome.Skipped.reason must not be null");}
    }

    record Rejected(String reason) implements StepOutcome {
        public Rejected {java.util.Objects.requireNonNull(reason, "StepOutcome.Rejected.reason must not be null");}
    }
}
