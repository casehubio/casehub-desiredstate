package io.casehub.desiredstate.goal.yaml;

import io.casehub.desiredstate.api.HumanGating;
import io.casehub.desiredstate.goal.GoalDefinition;
import io.casehub.desiredstate.goal.GoalRequirement;
import io.casehub.desiredstate.goal.ImpactKind;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class GoalYamlParserTest {

    private final GoalYamlParser parser = new GoalYamlParser();

    @Test
    void parsesCompleteGoalDefinition() throws IOException {
        String yaml = """
                      playbook: "1.0"
                      schema: goal
                      ---
                      #@goal(signal-cli-installed)
                      #@description("signal-cli binary available on PATH")
                      #@provides(command:signal-cli)
                      #@requires(homebrew-available)
                      #@priority(10)
                      
                      satisfied-when:
                        - command-check:
                            command: signal-cli --version
                      achieve:
                        - process:
                            command: brew
                            args:
                              - install
                              - signal-cli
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
                      playbook: "1.0"
                      schema: goal
                      ---
                      #@goal(sms-receive)
                      #@requires(capability: sms, sub: receive)
                      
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
    void parsesResourceRequirement() throws IOException {
        String yaml = """
                      playbook: "1.0"
                      schema: goal
                      ---
                      #@goal(select-number)
                      #@requires(resource: phone-number)
                      
                      satisfied-when:
                        - resource-check:
                            type: phone-number
                      """;

        GoalDefinition goal = parser.parse(yaml).goal();

        assertThat(goal.requires()).hasSize(1);
        GoalRequirement.Resource res = (GoalRequirement.Resource) goal.requires().getFirst();
        assertThat(res.resourceType()).isEqualTo("phone-number");
        assertThat(res.consumes()).isEmpty();
    }


    @Test
    void parsesGoapMetadata() throws IOException {
        String yaml = """
                      playbook: "1.0"
                      schema: goal
                      ---
                      #@goal(install-db)
                      #@effect(install-db=present, database-available=present)
                      #@cost(5.0)
                      #@benefit(0.2)
                      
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
                      playbook: "1.0"
                      schema: goal
                      ---
                      #@goal(install-tool)
                      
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
                      playbook: "1.0"
                      schema: goal
                      ---
                      description: "Missing goal annotation"
                      """;

        assertThatThrownBy(() -> parser.parse(yaml))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("#@goal");
    }

    @Test
    void rejectsOldFormatWithoutAnnotation() {
        String yaml = """
                      goal: signal-cli-installed
                      description: "old bespoke format"
                      provides:
                        - "command:signal-cli"
                      satisfied-when:
                        - command-check:
                            command: signal-cli --version
                      """;

        assertThatThrownBy(() -> parser.parse(yaml))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("#@goal");
    }


    @Test
    void minimalGoalDefinition() throws IOException {
        String yaml = """
                      playbook: "1.0"
                      schema: goal
                      ---
                      #@goal(minimal)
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

    @Test
    void parseCostAnnotation() throws IOException {
        String yaml = """
                      #@goal(test-goal)
                      #@cost(5)
                      achieve:
                        - echo:
                            message: hello
                      """;
        GoalParseResult result = parser.parse(yaml);
        assertThat(result.goal().metadata().get("cost")).isEqualTo(5.0);
    }

    @Test
    void parseEffectAnnotation() throws IOException {
        String yaml = """
                      #@goal(test-goal)
                      #@effect(database=present)
                      achieve:
                        - echo:
                            message: hello
                      """;
        GoalParseResult result = parser.parse(yaml);
        @SuppressWarnings("unchecked")
        Map<String, Boolean> effect = (Map<String, Boolean>) result.goal().metadata().get("effect");
        assertThat(effect).containsEntry("database", true);
    }

    @Test
    void parseBenefitAnnotation() throws IOException {
        String yaml = """
                      #@goal(test-goal)
                      #@benefit(3)
                      achieve:
                        - echo:
                            message: hello
                      """;
        GoalParseResult result = parser.parse(yaml);
        assertThat(result.goal().metadata().get("benefit")).isEqualTo(3.0);
    }

    @Test
    void parsePreconditionAnnotation() throws IOException {
        String yaml = """
                      #@goal(test-goal)
                      #@precondition(database=absent)
                      achieve:
                        - echo:
                            message: hello
                      """;
        GoalParseResult result = parser.parse(yaml);
        @SuppressWarnings("unchecked")
        Map<String, Boolean> precondition = (Map<String, Boolean>) result.goal().metadata().get("precondition");
        assertThat(precondition).containsEntry("database", false);
    }

    @Test
    void parseOnFailureAnnotation() throws IOException {
        String yaml = """
                      #@goal(test-goal)
                      #@on-failure(retry)
                      achieve:
                        - echo:
                            message: hello
                      """;
        GoalParseResult result = parser.parse(yaml);
        assertThat(result.goal().metadata().get("fault-policy")).isEqualTo("retry");
    }

    @Test
    void parseApprovalRequired() throws IOException {
        String yaml = """
                      #@goal(test-goal)
                      #@approval-required
                      achieve:
                        - echo:
                            message: hello
                      """;
        GoalParseResult result = parser.parse(yaml);
        assertThat(result.goal().humanGating()).isEqualTo(HumanGating.PROVISION_ONLY);
    }

    @Test
    void noApprovalRequiredDefaultsToNone() throws IOException {
        String yaml = """
                      #@goal(test-goal)
                      achieve:
                        - echo:
                            message: hello
                      """;
        GoalParseResult result = parser.parse(yaml);
        assertThat(result.goal().humanGating()).isEqualTo(HumanGating.NONE);
    }

    @Test
    void parseResultExposesAnnotations() throws IOException {
        String yaml = """
                      #@goal(test-goal)
                      #@cost(5)
                      #@benefit(3)
                      achieve:
                        - echo:
                            message: hello
                      """;
        GoalParseResult result = parser.parse(yaml);
        assertThat(result.annotations().forDocument("cost")).isPresent();
        assertThat(result.annotations().forDocument("benefit")).isPresent();
        assertThat(result.annotations().forDocument("nonexistent")).isEmpty();
    }

    @Test
    void extractAchieveSectionReturnsStepText() {
        String yaml = """
                      goal: test
                      achieve:
                        - echo:
                            message: hello
                        - process:
                            command: ls
                      priority: 10
                      """;
        String section = GoalYamlParser.extractAchieveSection(yaml);
        assertThat(section).contains("echo:");
        assertThat(section).contains("process:");
        assertThat(section).doesNotContain("priority:");
    }

    @Test
    void extractAchieveSectionReturnsNullWhenNoAchieve() {
        String yaml = """
                      goal: test
                      provides:
                        - something
                      """;
        assertThat(GoalYamlParser.extractAchieveSection(yaml)).isNull();
    }

    @Test
    void multipleAnnotationsCombined() throws IOException {
        String yaml = """
                      #@goal(full-annotations)
                      #@cost(10)
                      #@benefit(5)
                      #@effect(service=present, db=present)
                      #@precondition(network=absent)
                      #@on-failure(abort)
                      #@approval-required
                      achieve:
                        - echo:
                            message: deploy
                      """;
        GoalParseResult result = parser.parse(yaml);
        GoalDefinition  goal   = result.goal();
        assertThat(goal.metadata()).containsEntry("cost", 10.0);
        assertThat(goal.metadata()).containsEntry("benefit", 5.0);
        assertThat(goal.metadata()).containsEntry("fault-policy", "abort");
        assertThat(goal.metadata()).containsKey("effect");
        assertThat(goal.metadata()).containsKey("precondition");
        assertThat(goal.humanGating()).isEqualTo(HumanGating.PROVISION_ONLY);
    }

    @Test
    void parsesMultiDocumentGoalFile() throws IOException {
        String yaml = """
                      playbook: "1.0"
                      schema: goal
                      ---
                      #@goal(signal-cli-installed)
                      #@provides(command:signal-cli)
                      
                      satisfied-when:
                        - command-check:
                            command: signal-cli --version
                      achieve:
                        - process:
                            command: brew
                            args: [install, signal-cli]
                      ---
                      #@goal(signal-cli-running)
                      #@requires(signal-cli-installed)
                      
                      satisfied-when:
                        - health-check:
                            url: http://localhost:7583/api/v1/rpc
                      achieve:
                        - process:
                            command: signal-cli
                            args: [daemon, --tcp]
                      """;

        var goals = parser.parseAll(yaml);

        assertThat(goals).hasSize(2);
        assertThat(goals.get(0).name()).isEqualTo("signal-cli-installed");
        assertThat(goals.get(0).provides()).containsExactly("command:signal-cli");
        assertThat(goals.get(1).name()).isEqualTo("signal-cli-running");
        assertThat(goals.get(1).requires()).hasSize(1);
        assertThat(((GoalRequirement.Named) goals.get(1).requires().getFirst()).goalName())
                .isEqualTo("signal-cli-installed");
    }

    @Test
    void parsesOutputsAnnotation() throws Exception {
        String yaml = """
                #@goal(signal-number)
                #@outputs(provider, number, credentials)
                achieve:
                  - shell:
                      command: echo ok
                """;
        GoalDefinition goal = parser.parse(yaml).goal();
        assertThat(goal.outputs()).hasSize(3);
        assertThat(goal.outputs().get(0).name()).isEqualTo("provider");
        assertThat(goal.outputs().get(1).name()).isEqualTo("number");
        assertThat(goal.outputs().get(2).name()).isEqualTo("credentials");
    }

    @Test
    void parsesConsumesOnCapabilityRequires() throws Exception {
        String yaml = """
                #@goal(signal-registered)
                #@requires(capability: signal-number, consumes: {provider: DESTRUCTIVE, number: CHECK})
                achieve:
                  - shell:
                      command: echo ok
                """;
        GoalDefinition goal = parser.parse(yaml).goal();
        assertThat(goal.requires()).hasSize(1);
        GoalRequirement.Capability cap = (GoalRequirement.Capability) goal.requires().getFirst();
        assertThat(cap.name()).isEqualTo("signal-number");
        assertThat(cap.consumes()).hasSize(2);
        assertThat(cap.consumes().get(0).outputName()).isEqualTo("provider");
        assertThat(cap.consumes().get(0).impact()).isEqualTo(ImpactKind.DESTRUCTIVE);
        assertThat(cap.consumes().get(1).outputName()).isEqualTo("number");
        assertThat(cap.consumes().get(1).impact()).isEqualTo(ImpactKind.CHECK);
    }

    @Test
    void noOutputsAnnotationReturnsEmptyList() throws Exception {
        String yaml = """
                #@goal(simple)
                achieve:
                  - shell:
                      command: echo ok
                """;
        GoalDefinition goal = parser.parse(yaml).goal();
        assertThat(goal.outputs()).isEmpty();
    }

    @Test
    void requiresWithoutConsumesHasEmptyConsumes() throws Exception {
        String yaml = """
                #@goal(child)
                #@requires(parent)
                achieve:
                  - shell:
                      command: echo ok
                """;
        GoalDefinition goal = parser.parse(yaml).goal();
        GoalRequirement.Named named = (GoalRequirement.Named) goal.requires().getFirst();
        assertThat(named.consumes()).isEmpty();
    }

    @Test
    void parsesRollbackSteps() throws IOException {
        String yaml = """
                      playbook: "1.0"
                      schema: goal
                      ---
                      #@goal(register-signal)
                      #@provides(signal-registration)
                      achieve:
                        - json-rpc:
                            method: register
                            params:
                              account: "${number}"
                      rollback:
                        - json-rpc:
                            method: unregister
                            params:
                              account: "${number}"
                      """;
        GoalDefinition goal = parser.parse(yaml).goal();
        assertThat(goal.rollback()).hasSize(1);
        assertThat(goal.rollback().getFirst())
                .isInstanceOf(io.casehub.yaml.step.catalog.ResolvedStep.PluginStep.class);
    }

    @Test
    void rollbackDefaultsToEmptyWhenAbsent() throws IOException {
        String yaml = """
                      playbook: "1.0"
                      schema: goal
                      ---
                      #@goal(simple-goal)
                      #@provides(something)
                      achieve:
                        - shell:
                            command: echo hello
                      """;
        GoalDefinition goal = parser.parse(yaml).goal();
        assertThat(goal.rollback()).isEmpty();
    }
}
