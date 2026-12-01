package io.casehub.desiredstate.goal.spring;

import io.casehub.desiredstate.goal.GoalDefinition;
import io.casehub.desiredstate.goal.GoalPlanner;
import io.casehub.desiredstate.goal.GoalRegistry;
import io.casehub.desiredstate.goal.GoalStateEvaluator;
import io.casehub.desiredstate.goal.InMemoryGoalRegistry;
import io.casehub.desiredstate.goal.probe.ConditionProbeEvaluator;
import io.casehub.desiredstate.goal.resolver.BackwardChainingGoalPlanner;
import io.casehub.desiredstate.goal.yaml.GoalDiscovery;
import io.casehub.yaml.core.playbook.PlaybookCapabilities;
import io.casehub.yaml.core.playbook.PlaybookSchemaDescriptor;
import io.casehub.yaml.core.playbook.PlaybookSchemaRegistry;
import io.casehub.yaml.plugin.api.PluginRegistry;
import io.casehub.yaml.plugin.api.ServiceRegistry;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

import java.util.List;
import java.util.Set;

@AutoConfiguration
public class GoalAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public GoalPlanner goalPlanner() {
        return new BackwardChainingGoalPlanner();
    }

    @Bean
    @ConditionalOnMissingBean
    public GoalRegistry goalRegistry() {
        return new InMemoryGoalRegistry();
    }

    @Bean
    @ConditionalOnMissingBean
    public GoalStateEvaluator goalStateEvaluator(PluginRegistry pluginRegistry,
                                                 ServiceRegistry serviceRegistry) {
        return new ConditionProbeEvaluator(pluginRegistry, serviceRegistry);
    }

    @Bean
    public GoalRegistryPopulator goalRegistryPopulator(GoalRegistry registry,
                                                       ObjectProvider<PlaybookSchemaRegistry> schemaRegistry) {
        return new GoalRegistryPopulator(registry, schemaRegistry);
    }

    static class GoalRegistryPopulator implements SmartInitializingSingleton {
        private final GoalRegistry registry;
        private final ObjectProvider<PlaybookSchemaRegistry> schemaRegistry;

        GoalRegistryPopulator(GoalRegistry registry,
                              ObjectProvider<PlaybookSchemaRegistry> schemaRegistry) {
            this.registry = registry;
            this.schemaRegistry = schemaRegistry;
        }

        @Override
        public void afterSingletonsInstantiated() {
            GoalDiscovery discovery = new GoalDiscovery();
            List<GoalDefinition> goals = discovery.discover(
                    Thread.currentThread().getContextClassLoader());
            for (GoalDefinition goal : goals) {
                registry.register(goal);
            }

            schemaRegistry.ifAvailable(r -> r.register(
                    PlaybookSchemaDescriptor.builtIn("desired-state-goals",
                            Set.of(PlaybookCapabilities.DESIRED_STATE,
                                   PlaybookCapabilities.CONDITION_PROBES,
                                   PlaybookCapabilities.STEPS))));
        }
    }
}
