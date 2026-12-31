package io.casehub.desiredstate.plugin.spring;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.casehub.desiredstate.api.BeanRegistration;
import io.casehub.desiredstate.plugin.model.PluginModel;
import io.casehub.desiredstate.plugin.model.PluginParser;
import io.casehub.desiredstate.api.NodeProvisioner;
import io.casehub.desiredstate.plugin.runtime.PluginDescriptor;
import io.casehub.desiredstate.plugin.runtime.PluginDiscovery;

import io.casehub.desiredstate.plugin.runtime.PluginValidationException;
import io.casehub.desiredstate.plugin.runtime.PluginValidator;
import io.casehub.desiredstate.plugin.runtime.RuntimeVersion;
import io.casehub.yaml.core.condition.ConditionEvaluator;
import io.casehub.yaml.plugin.api.MapServiceRegistry;
import io.casehub.yaml.plugin.api.PluginRegistry;
import io.casehub.yaml.plugin.api.ServiceRegistry;
import io.casehub.yaml.step.catalog.AptPluginSource;
import io.casehub.yaml.step.catalog.CompositePluginRegistry;
import io.casehub.yaml.step.eval.CatalogStepRunner;
import io.casehub.yaml.step.eval.StepRunner;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.logging.Logger;

@AutoConfiguration
@ConditionalOnClass(PluginDescriptor.class)
public class DesiredStatePluginAutoConfiguration implements SmartInitializingSingleton {

    private static final Logger LOG = Logger.getLogger(
            DesiredStatePluginAutoConfiguration.class.getName());

    private final GenericApplicationContext context;

    public DesiredStatePluginAutoConfiguration(GenericApplicationContext context) {
        this.context = context;
    }

    @Override
    public void afterSingletonsInstantiated() {
        try {
            List<PluginModel> plugins = discoverPlugins();
            validatePluginRequires(plugins);
            var runner = context.getBean(StepRunner.class);
            var condEval = context.getBeanProvider(ConditionEvaluator.class)
                    .getIfAvailable(() -> new ConditionEvaluator(
                            (expr, bindings) -> Boolean.parseBoolean(expr.trim())));
            var evaluator = new io.casehub.yaml.step.eval.StructuralStepEvaluator(condEval);
            var credResolver = context.getBeanProvider(
                    io.casehub.platform.api.credentials.CredentialResolver.class)
                    .getIfAvailable(() -> ref -> java.util.Map.of());
            new PluginDiscovery().discoverAll(plugins, evaluator, runner, credResolver)
                                 .forEach(this::registerBean);
        } catch (IOException e) {
            throw new IllegalStateException("Failed to discover desired state plugins", e);
        }
    }

    @Bean
    @ConditionalOnMissingBean
    PluginRegistry pluginRegistry(ObjectProvider<ObjectMapper> objectMappers) {
        var registry = new CompositePluginRegistry();
        var mapper = objectMappers.getIfAvailable(ObjectMapper::new);
        new AptPluginSource(mapper).populate(registry);
        return registry;
    }

    @Bean
    @ConditionalOnMissingBean
    StepRunner stepRunner(PluginRegistry registry,
                          ObjectProvider<ServiceRegistry> serviceRegistries) {
        var services = serviceRegistries.getIfAvailable(MapServiceRegistry::new);
        return new CatalogStepRunner(registry, services);
    }

    @SuppressWarnings("unchecked")
    private <T> void registerBean(BeanRegistration reg) {
        context.registerBean(reg.name(), (Class<T>) reg.type(), () -> (T) reg.instance());
    }

    private List<PluginModel> discoverPlugins() throws IOException {
        List<PluginModel>                   plugins  = new ArrayList<>();
        PathMatchingResourcePatternResolver resolver = new PathMatchingResourcePatternResolver();

        for (String pattern : List.of("classpath*:META-INF/desiredstate/plugins/*.yaml",
                                      "classpath*:META-INF/desiredstate/plugins/*.yml")) {
            for (Resource resource : resolver.getResources(pattern)) {
                if (resource.isReadable()) {
                    try (InputStream is = resource.getInputStream()) {
                        PluginModel model = PluginParser.parse(is);
                        plugins.add(model);
                    }
                }
            }
        }
        return plugins;
    }

    private void validatePluginRequires(List<PluginModel> plugins) {
        Set<String> registeredTypes = new HashSet<>();
        context.getBeansOfType(NodeProvisioner.class)
               .values().forEach(p -> p.handledTypes().forEach(t -> registeredTypes.add(t.value())));

        Set<String> registeredPrimitives = new HashSet<>(PluginValidator.BUILT_IN_PRIMITIVES);
        var         pluginRegistry       = context.getBeanProvider(PluginRegistry.class).getIfAvailable();
        if (pluginRegistry != null) {
            registeredPrimitives.addAll(pluginRegistry.availableActions());
        }

        String runtimeVersion = RuntimeVersion.detect().version();

        Set<String> availableCapabilities = new HashSet<>();
        for (String prim : registeredPrimitives) {
            availableCapabilities.add("step.primitive:" + prim);
        }
        for (String type : registeredTypes) {
            availableCapabilities.add("resource.type:" + type);
        }
        List<io.casehub.plugin.manifest.PluginManifest> manifests = plugins.stream()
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
    }


}
