package io.casehub.desiredstate.goal.yaml;

import io.casehub.desiredstate.goal.GoalDefinition;
import io.casehub.yaml.core.condition.Truthiness;
import io.casehub.yaml.core.resolver.VariableResolver;
import io.casehub.yaml.plugin.api.PluginRegistry;

import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class GoalDiscovery {

    private static final String           GOAL_RESOURCE_PREFIX = "META-INF/desiredstate/goals/";
    private final        GoalYamlParser   parser;
    private final        VariableResolver variableResolver;

    public GoalDiscovery() {
        this(null, null);
    }

    public GoalDiscovery(PluginRegistry pluginRegistry, VariableResolver variableResolver) {
        this.parser           = new GoalYamlParser(pluginRegistry);
        this.variableResolver = variableResolver;
    }

    public List<GoalDefinition> discover(ClassLoader classLoader) {
        List<GoalDefinition> goals         = new ArrayList<>();
        Map<String, String>  sourcesByName = new HashMap<>();

        try {
            Enumeration<URL> resources = classLoader.getResources(GOAL_RESOURCE_PREFIX);
            while (resources.hasMoreElements()) {
                URL dirUrl = resources.nextElement();
                discoverFromUrl(classLoader, dirUrl, goals, sourcesByName);
            }
        } catch (IOException e) {
            throw new GoalDiscoveryException("Failed to scan classpath for goal definitions", e);
        }

        return List.copyOf(goals);
    }

    public List<GoalDefinition> discoverFromResources(ClassLoader classLoader, List<String> resourcePaths) {
        List<GoalDefinition> goals         = new ArrayList<>();
        Map<String, String>  sourcesByName = new HashMap<>();

        for (String path : resourcePaths) {
            try (InputStream is = classLoader.getResourceAsStream(path)) {
                if (is == null) {continue;}
                GoalParseResult result = parser.parse(is);
                if (!evaluateCondition(result)) {continue;}
                validateNoDuplicate(result.goal().name(), path, sourcesByName);
                goals.add(result.goal());
            } catch (IOException e) {
                throw new GoalDiscoveryException("Failed to parse goal definition: " + path, e);
            }
        }

        return List.copyOf(goals);
    }

    public List<GoalDefinition> discover(List<String> yamlTexts) {
        List<GoalDefinition> goals         = new ArrayList<>();
        Map<String, String>  sourcesByName = new HashMap<>();

        for (int i = 0; i < yamlTexts.size(); i++) {
            try {
                GoalParseResult result = parser.parse(yamlTexts.get(i));
                if (!evaluateCondition(result)) {continue;}
                String source = "inline-" + i;
                validateNoDuplicate(result.goal().name(), source, sourcesByName);
                goals.add(result.goal());
            } catch (IOException e) {
                throw new GoalDiscoveryException("Failed to parse inline goal definition", e);
            }
        }

        return List.copyOf(goals);
    }

    private void discoverFromUrl(ClassLoader classLoader, URL dirUrl,
                                 List<GoalDefinition> goals,
                                 Map<String, String> sourcesByName) {
        if (!"file".equals(dirUrl.getProtocol())) {
            return;
        }
        try {
            java.io.File   dir   = new java.io.File(dirUrl.toURI());
            java.io.File[] files = dir.isDirectory() ? dir.listFiles() : null;
            if (files == null) {return;}
            for (java.io.File f : files) {
                if (f.getName().endsWith(".yaml") || f.getName().endsWith(".yml")) {
                    String path = GOAL_RESOURCE_PREFIX + f.getName();
                    try (InputStream is = classLoader.getResourceAsStream(path)) {
                        if (is == null) {continue;}
                        GoalParseResult result = parser.parse(is);
                        if (!evaluateCondition(result)) {continue;}
                        validateNoDuplicate(result.goal().name(), path, sourcesByName);
                        goals.add(result.goal());
                    }
                }
            }
        } catch (java.net.URISyntaxException | IOException e) {
            throw new GoalDiscoveryException("Failed to scan goal directory: " + dirUrl, e);
        }
    }

    private boolean evaluateCondition(GoalParseResult result) {
        var conditionOpt = result.annotations().forDocument("condition");
        if (conditionOpt.isEmpty()) {return true;}
        if (variableResolver == null) {return true;}
        String rawCondition = conditionOpt.get().stringArg(0);
        String resolved     = variableResolver.resolveString(rawCondition, "goal-condition");
        return Truthiness.isTruthy(resolved);
    }

    private void validateNoDuplicate(String goalName, String source, Map<String, String> sourcesByName) {
        String existing = sourcesByName.put(goalName, source);
        if (existing != null) {
            throw new GoalDiscoveryException(
                    "Duplicate goal name '" + goalName + "': defined in both '"
                    + existing + "' and '" + source + "'");
        }
    }

    public static class GoalDiscoveryException extends RuntimeException {
        public GoalDiscoveryException(String message) {
            super(message);
        }

        public GoalDiscoveryException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
