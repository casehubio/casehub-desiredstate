package io.casehub.desiredstate.api;

import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RollbackRetryPolicyTest {

    @Test
    void backoffFor_exponentialGrowth() {
        var policy = new RollbackRetryPolicy(3, Duration.ofSeconds(1), 2.0,
                Duration.ofSeconds(30), Duration.ofSeconds(60));

        assertThat(policy.backoffFor(0)).isEqualTo(Duration.ZERO);
        assertThat(policy.backoffFor(1)).isEqualTo(Duration.ofSeconds(1));
        assertThat(policy.backoffFor(2)).isEqualTo(Duration.ofSeconds(2));
        assertThat(policy.backoffFor(3)).isEqualTo(Duration.ofSeconds(4));
    }

    @Test
    void backoffFor_cappedAtMaxBackoff() {
        var policy = new RollbackRetryPolicy(10, Duration.ofSeconds(10), 3.0,
                Duration.ofSeconds(30), Duration.ofSeconds(60));

        assertThat(policy.backoffFor(1)).isEqualTo(Duration.ofSeconds(10));
        assertThat(policy.backoffFor(2)).isEqualTo(Duration.ofSeconds(30));
        assertThat(policy.backoffFor(3)).isEqualTo(Duration.ofSeconds(30));
    }

    @Test
    void defaultPolicy_hasReasonableValues() {
        var policy = RollbackRetryPolicy.DEFAULT;

        assertThat(policy.maxRetries()).isEqualTo(3);
        assertThat(policy.initialBackoff()).isEqualTo(Duration.ofSeconds(1));
        assertThat(policy.backoffMultiplier()).isEqualTo(2.0);
        assertThat(policy.maxBackoff()).isEqualTo(Duration.ofSeconds(30));
        assertThat(policy.stepTimeout()).isEqualTo(Duration.ofSeconds(60));
    }

    @Test
    void nonePolicy_disablesRetry() {
        var policy = RollbackRetryPolicy.NONE;

        assertThat(policy.maxRetries()).isZero();
        assertThat(policy.hasTimeout()).isFalse();
    }

    @Test
    void rejectsNegativeRetries() {
        assertThatThrownBy(() -> new RollbackRetryPolicy(-1, Duration.ofSeconds(1), 2.0,
                Duration.ofSeconds(30), Duration.ofSeconds(60)))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsMultiplierBelowOne() {
        assertThatThrownBy(() -> new RollbackRetryPolicy(3, Duration.ofSeconds(1), 0.5,
                Duration.ofSeconds(30), Duration.ofSeconds(60)))
            .isInstanceOf(IllegalArgumentException.class);
    }
}
