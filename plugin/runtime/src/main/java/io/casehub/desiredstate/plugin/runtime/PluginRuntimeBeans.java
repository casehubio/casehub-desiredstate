package io.casehub.desiredstate.plugin.runtime;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.casehub.desiredstate.api.ActualStateAdapter;
import io.casehub.desiredstate.api.NodeProvisioner;
import io.casehub.desiredstate.api.NodeType;
import io.casehub.desiredstate.plugin.model.PluginModel;
import io.casehub.desiredstate.plugin.model.PluginParser;
import io.casehub.platform.api.credentials.CredentialResolver;
import io.casehub.yaml.core.condition.ConditionEvaluator;
import io.casehub.yaml.plugin.api.MapServiceRegistry;
import io.casehub.yaml.plugin.api.PluginRegistry;
import io.casehub.yaml.plugin.api.ServiceRegistry;
import io.casehub.yaml.step.catalog.AptPluginSource;
import io.casehub.yaml.step.catalog.CompositePluginRegistry;
import io.casehub.yaml.step.eval.CatalogStepRunner;
import io.casehub.yaml.step.eval.StepRunner;
import io.casehub.yaml.step.eval.StructuralStepEvaluator;
import io.quarkus.arc.DefaultBean;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Instance;
import jakarta.enterprise.inject.Produces;
import jakarta.inject.Singleton;

import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Logger;

@ApplicationScoped
public class PluginRuntimeBeans {

    private static final Logger LOG = Logger.getLogger(PluginRuntimeBeans.class.getName());
    private static final String PLUGIN_PATH = "META-INF/desiredstate/plugins/";

    @Produces
    @DefaultBean
    @ApplicationScoped
    PluginRegistry pluginRegistry(Instance<ObjectMapper> objectMappers) {
        var registry = new CompositePluginRegistry();
        var mapper = objectMappers.isResolvable()
                ? objectMappers.get() : new ObjectMapper();
        new AptPluginSource(mapper).populate(registry);
        return registry;
    }

    @Produces
    @DefaultBean
    @ApplicationScoped
    StepRunner stepRunner(PluginRegistry registry, Instance<ServiceRegistry> serviceRegistries) {
        var services = serviceRegistries.isResolvable()
                ? serviceRegistries.get()
                : new MapServiceRegistry();
        return new CatalogStepRunner(registry, services);
    }

    @Produces
    @DefaultBean
    @Singleton
    NodeProvisioner yamlPluginProvisioner(StepRunner runner,
                                          PluginRegistry pluginRegistry,
                                          Instance<ConditionEvaluator> conditionEvaluators,
                                          Instance<CredentialResolver> credentialResolvers) {
        Map<NodeType, PluginDescriptor> descriptors = discoverDescriptorMap(pluginRegistry);
        var condEval = conditionEvaluators.isResolvable()
                ? conditionEvaluators.get()
                : new ConditionEvaluator((expr, bindings) -> Boolean.parseBoolean(expr.trim()));
        var evaluator = new StructuralStepEvaluator(condEval);
        var credResolver = credentialResolvers.isResolvable()
                ? credentialResolvers.get()
                : (CredentialResolver) ref -> Map.of();
        return new YamlPluginProvisioner(descriptors, evaluator, runner, credResolver);
    }

    @Produces
    @DefaultBean
    @Singleton
    ActualStateAdapter yamlPluginActualStateAdapter(
            StepRunner runner,
            PluginRegistry pluginRegistry,
            Instance<ConditionEvaluator> conditionEvaluators,
            Instance<CredentialResolver> credentialResolvers) {
        Map<NodeType, PluginDescriptor> descriptors = discoverDescriptorMap(pluginRegistry);
        var condEval = conditionEvaluators.isResolvable()
                ? conditionEvaluators.get()
                : new ConditionEvaluator((expr, bindings) -> Boolean.parseBoolean(expr.trim()));
        var evaluator = new StructuralStepEvaluator(condEval);
        var credResolver = credentialResolvers.isResolvable()
                ? credentialResolvers.get()
                : (CredentialResolver) ref -> Map.of();
        return new YamlPluginActualStateAdapter(descriptors, evaluator, runner, credResolver);
    }

    void onStartup(@jakarta.enterprise.event.Observes io.quarkus.runtime.StartupEvent event,
                   Instance<NodeProvisioner> provisioners,
                   PluginRegistry pluginRegistry) {
        Set<String> registeredTypes = new HashSet<>();
        provisioners.forEach(p -> p.handledTypes().forEach(t -> registeredTypes.add(t.value())));

        Set<String> registeredPrimitives = new HashSet<>(PluginValidator.BUILT_IN_PRIMITIVES);
        registeredPrimitives.addAll(pluginRegistry.availableActions());

        String runtimeVersion = RuntimeVersion.detect().version();

        try {
            List<PluginModel> models = discoverPluginModels(pluginRegistry);
            Set<String> availableCapabilities = new HashSet<>();
            for (String prim : registeredPrimitives) {
                availableCapabilities.add("step.primitive:" + prim);
            }
            for (String type : registeredTypes) {
                availableCapabilities.add("resource.type:" + type);
            }
            List<io.casehub.plugin.manifest.PluginManifest> manifests = models.stream()
                .map(m -> new io.casehub.plugin.manifest.PluginManifest(
                    new io.casehub.plugin.manifest.PluginIdentity(m.header().type(), m.header().version(), null),
                    m.header().capabilities(), null, null, null))
                .toList();
            var violations = io.casehub.plugin.manifest.CapabilityValidator.validate(
                    manifests, runtimeVersion, availableCapabilities);
            if (!violations.isEmpty()) {
                throw new PluginValidationException("requires",
                                                    io.casehub.plugin.manifest.CapabilityValidator.formatViolations(violations));
            }
        } catch (IOException e) {
            LOG.severe("Failed to validate plugin requirements: " + e.getMessage());
        }
    }


    private Map<NodeType, PluginDescriptor> discoverDescriptorMap(PluginRegistry pluginRegistry) {
        Map<NodeType, PluginDescriptor> result = new LinkedHashMap<>();
        try {
            var discovery = new PluginDiscovery();
            for (PluginModel model : discoverPluginModels(pluginRegistry)) {
                for (var bean : discovery.discover(List.of(model))) {
                    if (bean.instance() instanceof PluginDescriptor desc) {
                        result.put(NodeType.of(desc.type()), desc);
                    }
                }
            }
        } catch (IOException e) {
            LOG.severe("Failed to discover YAML plugins: " + e.getMessage());
        }
        return result;
    }

    private List<PluginModel> discoverPluginModels(PluginRegistry pluginRegistry) throws IOException {
        List<PluginModel> models = new ArrayList<>();
        ClassLoader cl = Thread.currentThread().getContextClassLoader();
        Enumeration<URL> urls = cl.getResources(PLUGIN_PATH);
        while (urls.hasMoreElements()) {
            URL url = urls.nextElement();
            if ("file".equals(url.getProtocol())) {
                java.io.File dir = new java.io.File(url.getPath());
                java.io.File[] files = dir.listFiles(
                        (d, name) -> name.endsWith(".yaml") || name.endsWith(".yml"));
                if (files != null) {
                    for (java.io.File file : files) {
                        try (InputStream is = new java.io.FileInputStream(file)) {
                            models.add(PluginParser.parse(is, pluginRegistry));
                        }
                    }
                }
            }
        }
        return models;
    }
}
