package io.casehub.desiredstate.plugin.runtime;

import io.casehub.plugin.manifest.*;
import io.casehub.desiredstate.plugin.model.PluginModel;
import java.util.List;

public class ResourceCapabilityPublisher implements CapabilityPublisher {

    private final List<PluginModel> plugins;

    public ResourceCapabilityPublisher(List<PluginModel> plugins) {
        this.plugins = plugins;
    }

    @Override
    public List<PluginManifest> discover() {
        return plugins.stream().map(this::toManifest).toList();
    }

    private PluginManifest toManifest(PluginModel model) {
        var header = model.header();
        return new PluginManifest(
            new PluginIdentity(header.type(), header.version(), null),
            header.capabilities(),
            new PluginDiscoverability(header.description(), List.of(), List.of(), null, null),
            new PluginContent(ContentMode.REFERENCED, "yaml-resource", null),
            new PluginLifecycle(LifecycleStatus.ACTIVE, null));
    }
}
