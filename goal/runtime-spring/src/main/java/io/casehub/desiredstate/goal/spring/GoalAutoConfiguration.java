package io.casehub.desiredstate.goal.spring;

import io.casehub.desiredstate.goal.GoalDefinition;
import io.casehub.desiredstate.goal.GoalPlanner;
import io.casehub.desiredstate.goal.GoalRegistry;
import io.casehub.desiredstate.goal.GoalStateEvaluator;
import io.casehub.desiredstate.goal.InMemoryGoalRegistry;
import io.casehub.desiredstate.goal.probe.ConditionProbeEvaluator;
import io.casehub.desiredstate.goal.resolver.BackwardChainingGoalPlanner;
import io.casehub.desiredstate.goal.yaml.GoalDiscovery;
import io.casehub.yaml.plugin.api.PluginRegistry;
import io.casehub.yaml.plugin.api.ServiceRegistry;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

import java.util.List;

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
    public GoalRegistryPopulator goalRegistryPopulator(GoalRegistry registry) {
        return new GoalRegistryPopulator(registry);
    }

    static class GoalRegistryPopulator implements SmartInitializingSingleton {
        private final GoalRegistry registry;

        GoalRegistryPopulator(GoalRegistry registry) {
            this.registry = registry;
        }

        @Override
        public void afterSingletonsInstantiated() {
            GoalDiscovery discovery = new GoalDiscovery();
            List<GoalDefinition> goals = discovery.discoverFromResources(
                    Thread.currentThread().getContextClassLoader(),
                    discoverGoalResourcePaths());
            for (GoalDefinition goal : goals) {
                registry.register(goal);
            }
        }

        private List<String> discoverGoalResourcePaths() {
            try {
                var urls = Thread.currentThread().getContextClassLoader()
                                 .getResources("META-INF/desiredstate/goals");
                List<String> paths = new java.util.ArrayList<>();
                while (urls.hasMoreElements()) {
                    var url = urls.nextElement();
                    if ("file".equals(url.getProtocol())) {
                        java.io.File dir = new java.io.File(url.toURI());
                        java.io.File[] files = dir.isDirectory() ? dir.listFiles() : null;
                            if (files != null) {
                                for (java.io.File f : files) {
                                if (f.getName().endsWith(".yaml") || f.getName().endsWith(".yml")) {
                                    paths.add("META-INF/desiredstate/goals/" + f.getName());
                                }
                            }
                        }
                    }
                }
                return paths;
            } catch (Exception e) {
                return List.of();
            }
        }
    }
}
