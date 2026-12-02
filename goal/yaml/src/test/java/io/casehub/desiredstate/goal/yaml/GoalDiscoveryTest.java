package io.casehub.desiredstate.goal.yaml;

import io.casehub.desiredstate.goal.GoalDefinition;
import io.casehub.desiredstate.goal.GoalRequirement;
import io.casehub.yaml.core.resolver.VariableResolver;
import io.casehub.yaml.core.resolver.VariableSource;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class GoalDiscoveryTest {

    private final GoalDiscovery discovery = new GoalDiscovery();

    @Test
    void discoversGoalsFromClasspathResources() {
        List<GoalDefinition> goals = discovery.discoverFromResources(
                getClass().getClassLoader(),
                List.of(
                        "META-INF/desiredstate/goals/signal-cli-installed.yaml",
                        "META-INF/desiredstate/goals/signal-cli-running.yaml"));

        assertThat(goals).hasSize(2);

        GoalDefinition installed = goals.stream()
                .filter(g -> g.name().equals("signal-cli-installed"))
                .findFirst().orElseThrow();
        assertThat(installed.provides()).containsExactly("command:signal-cli");
        assertThat(installed.satisfiedWhen()).hasSize(1);
        assertThat(installed.satisfiedWhen().getFirst().stepType()).isEqualTo("command-check");
        assertThat(installed.priority()).isEqualTo(10);

        GoalDefinition running = goals.stream()
                .filter(g -> g.name().equals("signal-cli-running"))
                .findFirst().orElseThrow();
        assertThat(running.requires()).hasSize(1);
        assertThat(running.requires().getFirst()).isInstanceOf(GoalRequirement.Named.class);
        assertThat(((GoalRequirement.Named) running.requires().getFirst()).goalName())
                .isEqualTo("signal-cli-installed");
    }

    @Test
    void detectsDuplicateGoalNames() {
        assertThatThrownBy(() -> discovery.discoverFromResources(
                getClass().getClassLoader(),
                List.of(
                        "META-INF/desiredstate/goals/signal-cli-installed.yaml",
                        "META-INF/desiredstate/goals/signal-cli-installed.yaml")))
                .isInstanceOf(GoalDiscovery.GoalDiscoveryException.class)
                .hasMessageContaining("Duplicate goal name")
                .hasMessageContaining("signal-cli-installed");
    }

    @Test
    void skipsNonexistentResources() {
        List<GoalDefinition> goals = discovery.discoverFromResources(
                getClass().getClassLoader(),
                List.of("META-INF/desiredstate/goals/does-not-exist.yaml"));

        assertThat(goals).isEmpty();
    }


    @Test
    void conditionTrueRegistersGoal() {
        VariableResolver resolver = new VariableResolver(
                Map.of("config", (VariableSource) name -> "enabled".equals(name) ? "true" : null),
                Set.of());
        GoalDiscovery condDiscovery = new GoalDiscovery(null, resolver);
        String yaml = """
                      #@condition(${config.enabled})
                      #@goal(optional-feature)
                      achieve:
                        - echo:
                            message: enabled
                      """;
        List<GoalDefinition> goals = condDiscovery.discover(List.of(yaml));
        assertThat(goals).hasSize(1);
        assertThat(goals.getFirst().name()).isEqualTo("optional-feature");
    }

    @Test
    void conditionFalseSkipsGoal() {
        VariableResolver resolver = new VariableResolver(
                Map.of("config", (VariableSource) name -> "enabled".equals(name) ? "false" : null),
                Set.of());
        GoalDiscovery condDiscovery = new GoalDiscovery(null, resolver);
        String yaml = """
                      #@condition(${config.enabled})
                      #@goal(optional-feature)
                      achieve:
                        - echo:
                            message: enabled
                      """;
        List<GoalDefinition> goals = condDiscovery.discover(List.of(yaml));
        assertThat(goals).isEmpty();
    }

    @Test
    void noConditionAnnotationAlwaysRegisters() {
        VariableResolver resolver      = new VariableResolver(Map.of(), Set.of());
        GoalDiscovery    condDiscovery = new GoalDiscovery(null, resolver);
        String yaml = """
                      #@goal(always-on)
                      achieve:
                        - echo:
                            message: hello
                      """;
        List<GoalDefinition> goals = condDiscovery.discover(List.of(yaml));
        assertThat(goals).hasSize(1);
    }

    @Test
    void conditionWithNoResolverAlwaysRegisters() {
        GoalDiscovery noResolverDiscovery = new GoalDiscovery(null, null);
        String yaml = """
                      #@condition(${config.enabled})
                      #@goal(fallback)
                      achieve:
                        - echo:
                            message: hello
                      """;
        List<GoalDefinition> goals = noResolverDiscovery.discover(List.of(yaml));
        assertThat(goals).hasSize(1);
    }

}
