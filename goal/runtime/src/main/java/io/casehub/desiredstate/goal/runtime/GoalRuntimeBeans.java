package io.casehub.desiredstate.goal.runtime;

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
import io.casehub.desiredstate.goal.adapter.GoalNodeProvisioner;
import io.casehub.desiredstate.goal.probe.ConditionProbeEvaluator;
import io.casehub.desiredstate.goal.resolver.GoalResolver;
import io.casehub.desiredstate.goal.yaml.GoalDiscovery;
import io.casehub.yaml.step.eval.StepRunner;
import io.casehub.yaml.core.playbook.PlaybookCapabilities;
import io.casehub.yaml.core.playbook.PlaybookSchemaDescriptor;
import io.casehub.yaml.core.playbook.PlaybookSchemaRegistry;
import io.casehub.yaml.core.resolver.VariableResolver;
import io.casehub.yaml.plugin.api.PluginRegistry;
import io.casehub.yaml.plugin.api.ServiceRegistry;
import io.quarkus.arc.DefaultBean;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.enterprise.inject.Instance;
import jakarta.enterprise.inject.Produces;
import jakarta.inject.Inject;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

@ApplicationScoped
public class GoalRuntimeBeans {

    @Inject
    Instance<PlaybookSchemaRegistry> schemaRegistryInstance;

    @Produces
    @DefaultBean
    @ApplicationScoped
    public GoalPlanner goalPlanner(GoalResolutionStore resolutionStore) {
        return new GoalResolver(resolutionStore);
    }

    @Produces
    @DefaultBean
    @ApplicationScoped
    public GoalRegistry goalRegistry() {
        return new InMemoryGoalRegistry();
    }

    @Produces
    @DefaultBean
    @ApplicationScoped
    public GoalStateEvaluator goalStateEvaluator(PluginRegistry pluginRegistry,
                                                 ServiceRegistry serviceRegistry) {
        return new ConditionProbeEvaluator(pluginRegistry, serviceRegistry);
    }

    @Produces
    @DefaultBean
    @ApplicationScoped
    public GoalResolutionStore goalResolutionStore() {
        return new InMemoryGoalResolutionStore();
    }

    @Produces
    @DefaultBean
    @ApplicationScoped
    public GoalInvalidationCheckRegistry goalInvalidationCheckRegistry(Instance<GoalInvalidationCheck> checks) {
        List<GoalInvalidationCheck> all = new ArrayList<>();
        checks.forEach(all::add);
        return new GoalInvalidationCheckRegistry(all);
    }

    @Produces
    @DefaultBean
    @ApplicationScoped
    public GoalInvalidationEngine goalInvalidationEngine(GoalInvalidationCheckRegistry registry) {
        return new GoalInvalidationEngine(registry);
    }

    @Produces
    @DefaultBean
    @ApplicationScoped
    public GoalNodeProvisioner goalNodeProvisioner(Instance<StepRunner> stepRunnerInstance) {
        StepRunner runner;
        if (stepRunnerInstance.isResolvable()) {
            runner = stepRunnerInstance.get();
        } else {
            java.util.logging.Logger.getLogger(GoalRuntimeBeans.class.getName()).warning("No StepRunner available — GoalNodeProvisioner will no-op all steps");
            runner = (step, resolver) -> io.casehub.yaml.plugin.api.Result.of(java.util.Map.of());
        }
        return new GoalNodeProvisioner(runner);
    }

    @Produces
    @DefaultBean
    @ApplicationScoped
    public GoalGraphCompiler goalGraphCompiler(GoalResolutionStore resolutionStore) {
        return new GoalGraphCompiler(resolutionStore);
    }

    void onStartup(@Observes io.quarkus.runtime.StartupEvent event,
                   GoalRegistry registry,
                   PluginRegistry pluginRegistry,
                   Instance<VariableResolver> variableResolverInstance) {
        VariableResolver variableResolver = variableResolverInstance.isResolvable()
                                            ? variableResolverInstance.get() : null;
        GoalDiscovery discovery = new GoalDiscovery(pluginRegistry, variableResolver);
        List<GoalDefinition> goals = discovery.discover(
                Thread.currentThread().getContextClassLoader());
        for (GoalDefinition goal : goals) {
            registry.register(goal);
        }

        if (schemaRegistryInstance.isResolvable()) {
            schemaRegistryInstance.get().register(
                    PlaybookSchemaDescriptor.builtIn("desired-state-goals",
                                                     Set.of(PlaybookCapabilities.DESIRED_STATE,
                                                            PlaybookCapabilities.CONDITION_PROBES,
                                                            PlaybookCapabilities.STEPS)));
        }
    }
}
