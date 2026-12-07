package io.casehub.desiredstate.goal.spring;

import io.casehub.desiredstate.goal.GoalDefinition;
import io.casehub.desiredstate.goal.GoalInvalidationCheck;
import io.casehub.desiredstate.goal.GoalInvalidationCheckRegistry;
import io.casehub.desiredstate.goal.GoalInvalidationEngine;
import io.casehub.desiredstate.goal.GoalPlanner;
import io.casehub.desiredstate.goal.GoalRegistry;
import io.casehub.desiredstate.goal.GoalResolutionStore;
import io.casehub.desiredstate.goal.GoalStateEvaluator;
import io.casehub.desiredstate.goal.InMemoryGoalRegistry;
import io.casehub.desiredstate.goal.InMemoryGoalResolutionStore;
import io.casehub.desiredstate.goal.adapter.GoalGraphCompiler;
import io.casehub.desiredstate.goal.probe.ConditionProbeEvaluator;
import io.casehub.desiredstate.goal.resolver.GoalResolver;
import io.casehub.desiredstate.goal.adapter.GoalNodeProvisioner;
import io.casehub.desiredstate.goal.yaml.GoalDiscovery;
import io.casehub.yaml.step.eval.StepRunner;
import io.casehub.yaml.core.playbook.PlaybookCapabilities;
import io.casehub.yaml.core.playbook.PlaybookSchemaDescriptor;
import io.casehub.yaml.core.playbook.PlaybookSchemaRegistry;
import io.casehub.yaml.core.resolver.VariableResolver;
import io.casehub.yaml.plugin.api.PluginRegistry;
import io.casehub.yaml.plugin.api.ServiceRegistry;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Bean;

import java.util.List;
import java.util.Set;

@AutoConfiguration
public class GoalAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public GoalPlanner goalPlanner(GoalResolutionStore resolutionStore) {
        return new GoalResolver(resolutionStore);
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
    @ConditionalOnMissingBean
    public GoalResolutionStore goalResolutionStore() {
        return new InMemoryGoalResolutionStore();
    }

    @Bean
    @ConditionalOnMissingBean
    public GoalInvalidationCheckRegistry goalInvalidationCheckRegistry(
            List<GoalInvalidationCheck> checks) {
        return new GoalInvalidationCheckRegistry(checks != null ? checks : List.of());
    }

    @Bean
    @ConditionalOnMissingBean
    public GoalInvalidationEngine goalInvalidationEngine(
            GoalInvalidationCheckRegistry registry) {
        return new GoalInvalidationEngine(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public GoalNodeProvisioner goalNodeProvisioner(ObjectProvider<StepRunner> stepRunnerProvider) {
        StepRunner runner = stepRunnerProvider.getIfAvailable(() -> {
            java.util.logging.Logger.getLogger(GoalAutoConfiguration.class.getName()).warning("No StepRunner available — GoalNodeProvisioner will no-op all steps");
            return (step, resolver) -> io.casehub.yaml.plugin.api.Result.of(java.util.Map.of());
        });
        return new GoalNodeProvisioner(runner);
    }

    @Bean
    @ConditionalOnMissingBean
    public GoalGraphCompiler goalGraphCompiler(GoalResolutionStore resolutionStore) {
        return new GoalGraphCompiler(resolutionStore);
    }

    @Bean
    static ResolutionChangeStoreBeanPostProcessor resolutionChangeStoreBeanPostProcessor(
            ApplicationEventPublisher publisher) {
        return new ResolutionChangeStoreBeanPostProcessor(publisher);
    }

    @Bean
    @ConditionalOnMissingBean
    public SpringGoalInvalidationObserver springGoalInvalidationObserver(
            GoalInvalidationEngine engine,
            GoalPlanner planner,
            GoalRegistry registry,
            GoalStateEvaluator stateEvaluator,
            GoalResolutionStore resolutionStore) {
        return new SpringGoalInvalidationObserver(engine, planner, registry,
                                                   stateEvaluator, resolutionStore);
    }

    @Bean
    public GoalRegistryPopulator goalRegistryPopulator(GoalRegistry registry,
                                                       PluginRegistry pluginRegistry,
                                                       ObjectProvider<VariableResolver> variableResolver,
                                                       ObjectProvider<PlaybookSchemaRegistry> schemaRegistry) {
        return new GoalRegistryPopulator(registry, pluginRegistry, variableResolver, schemaRegistry);
    }

    static class GoalRegistryPopulator implements SmartInitializingSingleton {
        private final GoalRegistry                           registry;
        private final PluginRegistry                         pluginRegistry;
        private final ObjectProvider<VariableResolver>       variableResolver;
        private final ObjectProvider<PlaybookSchemaRegistry> schemaRegistry;

        GoalRegistryPopulator(GoalRegistry registry,
                              PluginRegistry pluginRegistry,
                              ObjectProvider<VariableResolver> variableResolver,
                              ObjectProvider<PlaybookSchemaRegistry> schemaRegistry) {
            this.registry         = registry;
            this.pluginRegistry   = pluginRegistry;
            this.variableResolver = variableResolver;
            this.schemaRegistry   = schemaRegistry;
        }

        @Override
        public void afterSingletonsInstantiated() {
            GoalDiscovery discovery = new GoalDiscovery(pluginRegistry,
                                                        variableResolver.getIfAvailable());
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
