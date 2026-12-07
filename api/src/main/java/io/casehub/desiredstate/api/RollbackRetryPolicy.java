package io.casehub.desiredstate.api;

import java.time.Duration;
import java.util.Objects;

public record RollbackRetryPolicy(
    int maxRetries,
    Duration initialBackoff,
    double backoffMultiplier,
    Duration maxBackoff,
    Duration stepTimeout
) {
    public static final RollbackRetryPolicy DEFAULT = new RollbackRetryPolicy(
        3, Duration.ofSeconds(1), 2.0, Duration.ofSeconds(30), Duration.ofSeconds(60));

    public static final RollbackRetryPolicy NONE = new RollbackRetryPolicy(
        0, Duration.ZERO, 1.0, Duration.ZERO, Duration.ZERO);

    public RollbackRetryPolicy {
        if (maxRetries < 0) throw new IllegalArgumentException("maxRetries must be >= 0");
        if (backoffMultiplier < 1.0) throw new IllegalArgumentException("backoffMultiplier must be >= 1.0");
        Objects.requireNonNull(initialBackoff);
        Objects.requireNonNull(maxBackoff);
        Objects.requireNonNull(stepTimeout);
    }

    public Duration backoffFor(int attempt) {
        if (attempt <= 0) return Duration.ZERO;
        long millis = initialBackoff.toMillis();
        for (int i = 1; i < attempt; i++) {
            millis = (long) (millis * backoffMultiplier);
        }
        return Duration.ofMillis(Math.min(millis, maxBackoff.toMillis()));
    }

    public boolean hasTimeout() {
        return !stepTimeout.isZero() && !stepTimeout.isNegative();
    }
}
