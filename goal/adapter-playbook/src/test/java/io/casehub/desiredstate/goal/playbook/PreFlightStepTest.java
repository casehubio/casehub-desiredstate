package io.casehub.desiredstate.goal.playbook;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class PreFlightStepTest {

    @Test
    void fourArgConstructorSetsNullFailureHandler() {
        var step = new PreFlightStep("goal", "step-type", Map.of(), null);
        assertThat(step.failureHandler()).isNull();
    }

    @Test
    void fiveArgConstructorCarriesFailureHandler() {
        var handler = new PreFlightStep.FailureHandler("request-intervention",
                Map.of("reason", "CAPTCHA required"));
        var step = new PreFlightStep("goal", "step-type", Map.of(), null, handler);
        assertThat(step.failureHandler()).isNotNull();
        assertThat(step.failureHandler().stepType()).isEqualTo("request-intervention");
        assertThat(step.failureHandler().params()).containsEntry("reason", "CAPTCHA required");
    }

    @Test
    void failureHandlerParamsAreImmutable() {
        var handler = new PreFlightStep.FailureHandler("request-intervention",
                new HashMap<>(Map.of("reason", "test")));
        assertThat(handler.params()).isUnmodifiable();
    }

    @Test
    void failureHandlerNullParamsDefaultsToEmptyMap() {
        var handler = new PreFlightStep.FailureHandler("request-intervention", null);
        assertThat(handler.params()).isEmpty();
    }
}
