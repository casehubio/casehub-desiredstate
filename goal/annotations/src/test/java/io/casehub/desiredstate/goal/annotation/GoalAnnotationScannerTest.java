package io.casehub.desiredstate.goal.annotation;

import io.casehub.desiredstate.goal.GoalDefinition;
import io.casehub.desiredstate.goal.GoalRequirement;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class GoalAnnotationScannerTest {

    private final GoalAnnotationScanner scanner = new GoalAnnotationScanner();

    @Goal(value = "signal-cli-installed", description = "signal-cli on PATH", priority = 10)
    @Provides({"command:signal-cli"})
    @Requires({"homebrew"})
    @SatisfiedWhen(step = "command-check", params = {"command=signal-cli --version"})
    static class SignalCliGoal {}

    @Test
    void scansFullyAnnotatedGoal() {
        GoalDefinition goal = scanner.scan(SignalCliGoal.class);

        assertThat(goal.name()).isEqualTo("signal-cli-installed");
        assertThat(goal.description()).isEqualTo("signal-cli on PATH");
        assertThat(goal.priority()).isEqualTo(10);
        assertThat(goal.provides()).containsExactly("command:signal-cli");
        assertThat(goal.requires()).hasSize(1);
        assertThat(goal.requires().getFirst()).isInstanceOf(GoalRequirement.Named.class);
        assertThat(((GoalRequirement.Named) goal.requires().getFirst()).goalName())
                .isEqualTo("homebrew");
        assertThat(goal.satisfiedWhen()).hasSize(1);
        assertThat(goal.satisfiedWhen().getFirst().stepType()).isEqualTo("command-check");
        assertThat(goal.satisfiedWhen().getFirst().params()).containsEntry("command", "signal-cli --version");
    }

    @Goal("minimal")
    static class MinimalGoal {}

    @Test
    void scansMinimalGoal() {
        GoalDefinition goal = scanner.scan(MinimalGoal.class);

        assertThat(goal.name()).isEqualTo("minimal");
        assertThat(goal.description()).isEmpty();
        assertThat(goal.priority()).isZero();
        assertThat(goal.provides()).isEmpty();
        assertThat(goal.requires()).isEmpty();
        assertThat(goal.satisfiedWhen()).isEmpty();
    }

    static class NotAGoal {}

    @Test
    void throwsForNonAnnotatedClass() {
        assertThatThrownBy(() -> scanner.scan(NotAGoal.class))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("@Goal");
    }
}
