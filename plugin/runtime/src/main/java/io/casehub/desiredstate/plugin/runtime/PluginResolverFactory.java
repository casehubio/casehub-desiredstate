package io.casehub.desiredstate.plugin.runtime;

import io.casehub.desiredstate.api.DesiredNode;
import io.casehub.desiredstate.plugin.api.YamlNodeSpec;
import io.casehub.platform.api.credentials.CredentialResolver;
import io.casehub.yaml.core.resolver.VariableResolver;
import io.casehub.yaml.plugin.api.DomainVariableSource;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

final class PluginResolverFactory {

    private PluginResolverFactory() {}

    static VariableResolver buildResolver(DesiredNode node, PluginDescriptor plugin,
                                          CredentialResolver credentialResolver) {
        Map<String, Object>              specFields = extractSpecFields(node);
        Map<String, Map<String, String>> authMap    = new HashMap<>();
        for (Map.Entry<String, String> entry : plugin.authCredentialRefs().entrySet()) {
            authMap.put(entry.getKey(), credentialResolver.resolve(entry.getValue()));
        }

        var sources = new ArrayList<DomainVariableSource>();
        sources.add(new SpecVariableSource(specFields));
        if (!authMap.isEmpty()) {
            sources.add(new AuthVariableSource(authMap));
        }
        return new VariableResolver(Map.of(), Set.of()).withDomainSources(sources);
    }

    static Map<String, Object> extractSpecFields(DesiredNode node) {
        if (node.spec() instanceof YamlNodeSpec yamlSpec) {
            return yamlSpec.fields();
        }
        return Map.of();
    }
}
