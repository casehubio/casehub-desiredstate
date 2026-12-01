package io.casehub.desiredstate.goal.yaml;

import io.casehub.desiredstate.goal.GoalDefinition;
import io.casehub.desiredstate.goal.GoalRequirement;
import org.junit.jupiter.api.Test;

import java.io.IOException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class GoalYamlParserTest {

    private final GoalYamlParser parser = new GoalYamlParser();

    @Test
    void parsesCompleteGoalDefinition() throws IOException {
        String yaml = """
                goal: signal-cli-installed
                description: "signal-cli binary available on PATH"
                provides:
                  - "command:signal-cli"
                requires:
                  - homebrew-available
                satisfied-when:
                  - command-check:
                      command: signal-cli --version
                achieve:
                  - process:
                      command: brew
                      args:
                        - install
                        - signal-cli
                priority: 10
                """;

        GoalDefinition goal = parser.parse(yaml).goal();

        assertThat(goal.name()).isEqualTo("signal-cli-installed");
        assertThat(goal.description()).isEqualTo("signal-cli binary available on PATH");
        assertThat(goal.provides()).containsExactly("command:signal-cli");
        assertThat(goal.requires()).hasSize(1);
        assertThat(goal.requires().getFirst()).isInstanceOf(GoalRequirement.Named.class);
        assertThat(((GoalRequirement.Named) goal.requires().getFirst()).goalName())
                .isEqualTo("homebrew-available");
        assertThat(goal.satisfiedWhen()).hasSize(1);
        assertThat(goal.satisfiedWhen().getFirst().stepType()).isEqualTo("command-check");
        assertThat(goal.achieve()).hasSize(1);
        assertThat(((io.casehub.yaml.step.catalog.ResolvedStep.PluginStep) goal.achieve().getFirst()).name()).isEqualTo("process");
        assertThat(goal.priority()).isEqualTo(10);
    }

    @Test
    void parsesCapabilityRequirement() throws IOException {
        String yaml = """
                goal: sms-receive
                requires:
                  - capability: sms
                    sub: receive
                satisfied-when:
                  - capability-check:
                      name: sms
                      sub: receive
                """;

        GoalDefinition goal = parser.parse(yaml).goal();

        assertThat(goal.requires()).hasSize(1);
        GoalRequirement.Capability cap = (GoalRequirement.Capability) goal.requires().getFirst();
        assertThat(cap.name()).isEqualTo("sms");
        assertThat(cap.sub()).isEqualTo("receive");
    }

    @Test
    void parsesGoapMetadata() throws IOException {
        String yaml = """
                      #@goal(install-db)
                      #@effect(install-db=present, database-available=present)
                      #@cost(5.0)
                      #@benefit(0.2)
                      goal: install-db
                      achieve:
                        - process:
                            command: apt install postgresql
                      """;

        GoalDefinition goal = parser.parse(yaml).goal();

        assertThat(goal.metadata()).containsKey("effect");
        assertThat(goal.metadata()).containsEntry("cost", 5.0);
        assertThat(goal.metadata()).containsEntry("benefit", 0.2);
    }

    @Test
    void parsesConditionalAchieve() throws IOException {
        String yaml = """
                goal: install-tool
                achieve:
                  - when: ${platform.os} == 'macos'
                    process:
                      command: brew
                      args: [install, tool]
                  - when: ${platform.os} == 'linux'
                    process:
                      command: apt
                      args: [install, -y, tool]
                """;

        GoalDefinition goal = parser.parse(yaml).goal();

        assertThat(goal.achieve()).hasSize(2);
        assertThat(goal.achieve().get(0)).isInstanceOf(io.casehub.yaml.step.catalog.ResolvedStep.PluginStep.class);
        var step0 = (io.casehub.yaml.step.catalog.ResolvedStep.PluginStep) goal.achieve().get(0);
        var step1 = (io.casehub.yaml.step.catalog.ResolvedStep.PluginStep) goal.achieve().get(1);
        assertThat(step0.decorators().get("when")).isEqualTo("${platform.os} == 'macos'");
        assertThat(step1.decorators().get("when")).isEqualTo("${platform.os} == 'linux'");
    }

    @Test
    void missingGoalFieldThrows() {
        String yaml = """
                description: "Missing goal name"
                """;

        assertThatThrownBy(() -> parser.parse(yaml))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("goal");
    }

    @Test
    void minimalGoalDefinition() throws IOException {
        String yaml = """
                goal: minimal
                """;

        GoalDefinition goal = parser.parse(yaml).goal();

        assertThat(goal.name()).isEqualTo("minimal");
        assertThat(goal.description()).isEmpty();
        assertThat(goal.provides()).isEmpty();
        assertThat(goal.requires()).isEmpty();
        assertThat(goal.satisfiedWhen()).isEmpty();
        assertThat(goal.achieve()).isEmpty();
        assertThat(goal.metadata()).isEmpty();
    }
}
