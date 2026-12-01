package io.casehub.desiredstate.plugin.runtime;

import io.casehub.desiredstate.api.DeprovisionContext;
import io.casehub.desiredstate.api.DeprovisionResult;
import io.casehub.desiredstate.api.DesiredNode;
import io.casehub.desiredstate.api.NodeProvisioner;
import io.casehub.desiredstate.api.NodeType;
import io.casehub.desiredstate.api.ProvisionContext;
import io.casehub.desiredstate.api.ProvisionResult;
import io.casehub.desiredstate.api.ResumeContext;
import io.casehub.desiredstate.api.ResumeResult;
import io.casehub.desiredstate.api.SuspendContext;
import io.casehub.desiredstate.api.SuspendResult;
import io.casehub.desiredstate.plugin.api.YamlNodeSpec;
import io.casehub.platform.api.credentials.CredentialResolver;
import io.casehub.yaml.core.resolver.VariableResolver;
import io.casehub.yaml.step.catalog.ResolvedStep;
import io.casehub.yaml.step.eval.StepRunner;
import io.casehub.yaml.step.eval.StructuralStepEvaluator;

import java.time.Duration;
import java.util.Map;
import java.util.Set;

public class YamlPluginProvisioner implements NodeProvisioner {

    private final Map<NodeType, PluginDescriptor> plugins;
    private final StructuralStepEvaluator         evaluator;
    private final StepRunner                      runner;
    private final CredentialResolver              credentialResolver;

    public YamlPluginProvisioner(Map<NodeType, PluginDescriptor> plugins,
                                 StructuralStepEvaluator evaluator,
                                 StepRunner runner,
                                 CredentialResolver credentialResolver) {
        this.plugins            = Map.copyOf(plugins);
        this.evaluator          = evaluator;
        this.runner             = runner;
        this.credentialResolver = credentialResolver;
    }

    @Override
    public Set<NodeType> handledTypes() {
        return plugins.keySet();
    }

    @Override
    public Duration resyncInterval() {
        return plugins.values().stream()
                      .map(PluginDescriptor::resyncInterval)
                      .min(Duration::compareTo)
                      .orElse(Duration.ofMinutes(5));
    }

    @Override
    public ProvisionResult provision(DesiredNode node, ProvisionContext context) {
        PluginDescriptor plugin = plugins.get(node.type());
        if (plugin == null) {
            return new ProvisionResult.Failed(
                    "No plugin registered for type: " + node.type());
        }
        try {
            Map<String, Object> specFields = extractSpecFields(node);
            PluginSpecValidator.validate(plugin.type(), specFields, plugin.specSchema());
            VariableResolver resolver = buildResolver(node, plugin);
            ResolvedStep     block    = new ResolvedStep.BlockStep(null, plugin.provisionSteps(), Map.of());
            evaluator.evaluate(block, resolver, runner);
            return new ProvisionResult.Success();
        } catch (RuntimeException e) {
            return new ProvisionResult.Failed(e.getMessage());
        }
    }

    @Override
    public DeprovisionResult deprovision(DesiredNode node, DeprovisionContext context) {
        PluginDescriptor plugin = plugins.get(node.type());
        if (plugin == null) {
            return new DeprovisionResult.Failed(
                    "No plugin registered for type: " + node.type());
        }
        try {
            Map<String, Object> specFields = extractSpecFields(node);
            PluginSpecValidator.validate(plugin.type(), specFields, plugin.specSchema());
            VariableResolver resolver = buildResolver(node, plugin);
            ResolvedStep     block    = new ResolvedStep.BlockStep(null, plugin.deprovisionSteps(), Map.of());
            evaluator.evaluate(block, resolver, runner);
            return new DeprovisionResult.Success();
        } catch (RuntimeException e) {
            return new DeprovisionResult.Failed(e.getMessage());
        }
    }

    @Override
    public SuspendResult suspend(DesiredNode node, SuspendContext context) {
        PluginDescriptor plugin = plugins.get(node.type());
        if (plugin == null) {
            return new SuspendResult.Failed(
                    "No plugin registered for type: " + node.type());
        }
        if (plugin.suspendSteps().isEmpty()) {
            return new SuspendResult.Failed(
                    "Plugin '" + plugin.type() + "' does not define suspend steps");
        }
        try {
            Map<String, Object> specFields = extractSpecFields(node);
            PluginSpecValidator.validate(plugin.type(), specFields, plugin.specSchema());
            VariableResolver resolver = buildResolver(node, plugin);
            ResolvedStep     block    = new ResolvedStep.BlockStep(null, plugin.suspendSteps(), Map.of());
            evaluator.evaluate(block, resolver, runner);
            return new SuspendResult.Success();
        } catch (RuntimeException e) {
            return new SuspendResult.Failed(e.getMessage());
        }
    }

    @Override
    public ResumeResult resume(DesiredNode node, ResumeContext context) {
        PluginDescriptor plugin = plugins.get(node.type());
        if (plugin == null) {
            return new ResumeResult.Failed(
                    "No plugin registered for type: " + node.type());
        }
        if (plugin.resumeSteps().isEmpty()) {
            return new ResumeResult.Failed(
                    "Plugin '" + plugin.type() + "' does not define resume steps");
        }
        try {
            Map<String, Object> specFields = extractSpecFields(node);
            PluginSpecValidator.validate(plugin.type(), specFields, plugin.specSchema());
            VariableResolver resolver = buildResolver(node, plugin);
            ResolvedStep     block    = new ResolvedStep.BlockStep(null, plugin.resumeSteps(), Map.of());
            evaluator.evaluate(block, resolver, runner);
            return new ResumeResult.Success();
        } catch (RuntimeException e) {
            return new ResumeResult.Failed(e.getMessage());
        }
    }

    @Override
    public boolean supportsStatefulLifecycle() {
        return plugins.values().stream()
                      .anyMatch(p -> !p.suspendSteps().isEmpty() || !p.resumeSteps().isEmpty());
    }


    private VariableResolver buildResolver(DesiredNode node, PluginDescriptor plugin) {
        Map<String, Object>              specFields = extractSpecFields(node);
        Map<String, Map<String, String>> authMap    = new java.util.HashMap<>();
        for (Map.Entry<String, String> entry : plugin.authCredentialRefs().entrySet()) {
            authMap.put(entry.getKey(), credentialResolver.resolve(entry.getValue()));
        }

        var sources = new java.util.ArrayList<io.casehub.yaml.plugin.api.DomainVariableSource>();
        sources.add(new SpecVariableSource(specFields));
        if (!authMap.isEmpty()) {
            sources.add(new AuthVariableSource(authMap));
        }
        return new VariableResolver(Map.of(), Set.of()).withDomainSources(sources);
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> extractSpecFields(DesiredNode node) {
        if (node.spec() instanceof YamlNodeSpec yamlSpec) {
            return yamlSpec.fields();
        }
        return Map.of();
    }
}
