package io.casehub.desiredstate.plugin.model;

import io.casehub.plugin.manifest.PluginCapabilities;

import java.util.Map;

public record PluginHeader(
        String type,
        String version,
        String resyncInterval,
        Map<String, PluginAuthStanza> auth,
        String description,
        PluginCapabilities capabilities
) {
    public PluginHeader {
        if (capabilities == null) { capabilities = PluginCapabilities.NONE; }
    }
}
