package io.casehub.desiredstate.plugin.runtime;

import io.casehub.desiredstate.plugin.model.PluginModel;
import io.casehub.desiredstate.plugin.model.PluginRequires;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;

public final class PluginRequiresValidator {

    public record RequiresViolation(String pluginType, String pluginVersion, String message) {}

    public static List<RequiresViolation> validate(
            Collection<PluginModel> plugins,
            String runtimeVersion,
            Set<String> registeredPrimitives,
            Set<String> registeredTypes) {

        List<RequiresViolation> violations = new ArrayList<>();

        for (PluginModel plugin : plugins) {
            var header = plugin.header();
            PluginRequires requires = header.requires();
            if (requires == null || requires.equals(PluginRequires.NONE)) {
                continue;
            }

            String type = header.type();
            String version = header.version();

            requires.runtimeVersionRange().ifPresent(range -> {
                if (!"unknown".equals(runtimeVersion)
                        && !VersionRangeChecker.contains(range, runtimeVersion)) {
                    violations.add(new RequiresViolation(type, version,
                        "Runtime version %s is outside required range %s"
                            .formatted(runtimeVersion, range)));
                }
            });

            for (String primitive : requires.primitives()) {
                if (!registeredPrimitives.contains(primitive)) {
                    violations.add(new RequiresViolation(type, version,
                        "Required primitive '%s' is not registered".formatted(primitive)));
                }
            }

            for (String requiredType : requires.types()) {
                if (!registeredTypes.contains(requiredType)) {
                    violations.add(new RequiresViolation(type, version,
                        "Required type '%s' has no provisioner".formatted(requiredType)));
                }
            }
        }

        return List.copyOf(violations);
    }

    public static String formatViolations(List<RequiresViolation> violations) {
        var sb = new StringBuilder("Plugin validation failed:\n");
        var byPlugin = new LinkedHashMap<String, List<RequiresViolation>>();
        for (var v : violations) {
            byPlugin.computeIfAbsent(v.pluginType() + " v" + v.pluginVersion(),
                k -> new ArrayList<>()).add(v);
        }
        for (var entry : byPlugin.entrySet()) {
            sb.append("  ").append(entry.getKey()).append(":\n");
            for (var v : entry.getValue()) {
                sb.append("    - ").append(v.message()).append("\n");
            }
        }
        return sb.toString().stripTrailing();
    }

    private PluginRequiresValidator() {}
}
