package io.casehub.desiredstate.goal.runtime;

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
import io.quarkus.arc.DefaultBean;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.enterprise.inject.Instance;
import jakarta.enterprise.inject.Produces;
import jakarta.inject.Inject;

import java.util.List;
import java.util.Set;

@ApplicationScoped
public class GoalRuntimeBeans {

    @Inject
    Instance<PlaybookSchemaRegistry> schemaRegistryInstance;

    @Produces
    @DefaultBean
    @ApplicationScoped
    public GoalPlanner goalPlanner() {
        return new BackwardChainingGoalPlanner();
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

    void onStartup(@Observes io.quarkus.runtime.StartupEvent event,
                   GoalRegistry registry) {
        GoalDiscovery discovery = new GoalDiscovery();
        List<GoalDefinition> goals = discovery.discoverFromResources(
                Thread.currentThread().getContextClassLoader(),
                discoverGoalResourcePaths());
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
