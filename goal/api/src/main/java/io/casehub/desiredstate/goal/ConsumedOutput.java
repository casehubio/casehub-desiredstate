package io.casehub.desiredstate.goal;

import java.util.Objects;

public record ConsumedOutput(String outputName, ImpactKind impact) {
    public ConsumedOutput {
        Objects.requireNonNull(outputName, "outputName must not be null");
        Objects.requireNonNull(impact, "impact must not be null");
    }
}
