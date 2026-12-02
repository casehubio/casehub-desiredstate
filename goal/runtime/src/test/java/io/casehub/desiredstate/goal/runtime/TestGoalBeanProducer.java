package io.casehub.desiredstate.goal.runtime;

import io.casehub.yaml.core.resolver.VariableResolver;
import io.casehub.yaml.plugin.api.Definition;
import io.casehub.yaml.plugin.api.PluginRegistry;
import io.casehub.yaml.plugin.api.ServiceRegistry;
import io.quarkus.arc.DefaultBean;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Produces;

import java.util.Map;
import java.util.Set;

@ApplicationScoped
public class TestGoalBeanProducer {

    @Produces
    @DefaultBean
    @ApplicationScoped
    PluginRegistry pluginRegistry() {
        return new PluginRegistry() {
            @Override
            public void register(Definition definition)                         {}

            @Override
            public java.util.Optional<Definition> unregister(String actionName) {return java.util.Optional.empty();}

            @Override
            public java.util.Optional<Definition> resolve(String actionName)    {return java.util.Optional.empty();}

            @Override
            public java.util.Set<String> availableActions()                     {return java.util.Set.of();}
        };
    }

    @Produces
    @DefaultBean
    @ApplicationScoped
    ServiceRegistry serviceRegistry() {
        return new ServiceRegistry() {
            @Override
            public <T> T lookup(Class<T> serviceType) {
                return null;
            }
        };
    }

    @Produces
    @ApplicationScoped
    VariableResolver variableResolver() {
        return new VariableResolver(Map.of(), Set.of());
    }
}
