package io.casehub.desiredstate.goal.yaml;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import io.casehub.desiredstate.goal.ConditionProbe;
import io.casehub.desiredstate.goal.GoalDefinition;
import io.casehub.desiredstate.goal.GoalRequirement;
import io.casehub.yaml.plugin.api.PluginRegistry;
import io.casehub.yaml.step.catalog.ResolvedStep;
import io.casehub.yaml.step.catalog.Walker;

import com.fasterxml.jackson.core.type.TypeReference;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class GoalYamlParser {

    private static final ObjectMapper YAML = new ObjectMapper(new YAMLFactory());

    private final PluginRegistry pluginRegistry;

    public GoalYamlParser() {
        this(null);
    }

    public GoalYamlParser(PluginRegistry pluginRegistry) {
        this.pluginRegistry = pluginRegistry;
    }

    public GoalDefinition parse(String yamlContent) throws IOException {
        JsonNode root = YAML.readTree(yamlContent);
        return parseNode(root);
    }

    public GoalDefinition parse(InputStream input) throws IOException {
        JsonNode root = YAML.readTree(input);
        return parseNode(root);
    }

    public List<GoalDefinition> parseAll(String yamlContent) throws IOException {
        List<GoalDefinition> goals = new ArrayList<>();
        Iterator<JsonNode> docs = YAML.readTree(yamlContent).isArray()
                ? YAML.readTree(yamlContent).elements()
                : List.of(YAML.readTree(yamlContent)).iterator();
        while (docs.hasNext()) {
            goals.add(parseNode(docs.next()));
        }
        return goals;
    }

    private GoalDefinition parseNode(JsonNode root) {
        String name = requireField(root, "goal");
        String description = textOrDefault(root, "description", "");
        int priority = root.has("priority") ? root.get("priority").asInt() : 0;
        String forEach = textOrDefault(root, "for-each", null);

        Set<String> provides = parseProvides(root);
        List<GoalRequirement> requires = parseRequires(root);
        List<ConditionProbe> satisfiedWhen = parseSatisfiedWhen(root);
        List<ResolvedStep> achieve = parseAchieve(root);
        Map<String, Object> metadata = parseMetadata(root);

        return new GoalDefinition(name, description, provides, requires,
                satisfiedWhen, achieve, metadata, priority, forEach);
    }

    private Set<String> parseProvides(JsonNode root) {
        if (!root.has("provides")) return Set.of();
        JsonNode node = root.get("provides");
        Set<String> result = new HashSet<>();
        if (node.isArray()) {
            node.forEach(item -> result.add(item.asText()));
        } else if (node.isTextual()) {
            result.add(node.asText());
        } else if (node.isObject()) {
            node.fields().forEachRemaining(e -> result.add(e.getKey() + ":" + e.getValue().asText()));
        }
        return result;
    }

    private List<GoalRequirement> parseRequires(JsonNode root) {
        if (!root.has("requires")) return List.of();
        JsonNode node = root.get("requires");
        List<GoalRequirement> result = new ArrayList<>();
        if (node.isArray()) {
            node.forEach(item -> {
                if (item.isTextual()) {
                    result.add(GoalRequirement.named(item.asText()));
                } else if (item.isObject() && item.has("capability")) {
                    String cap = item.get("capability").asText();
                    String sub = item.has("sub") ? item.get("sub").asText() : null;
                    result.add(GoalRequirement.capability(cap, sub));
                }
            });
        } else if (node.isTextual()) {
            result.add(GoalRequirement.named(node.asText()));
        }
        return result;
    }

    private List<ConditionProbe> parseSatisfiedWhen(JsonNode root) {
        if (!root.has("satisfied-when")) return List.of();
        JsonNode node = root.get("satisfied-when");
        List<ConditionProbe> result = new ArrayList<>();
        if (node.isArray()) {
            node.forEach(item -> {
                if (item.isObject()) {
                    item.fields().forEachRemaining(e -> {
                        String stepType = e.getKey();
                        Map<String, Object> params = nodeToMap(e.getValue());
                        result.add(ConditionProbe.of(stepType, params));
                    });
                }
            });
        }
        return result;
    }

    private List<ResolvedStep> parseAchieve(JsonNode root) {
        if (!root.has("achieve")) return List.of();
        JsonNode node = root.get("achieve");
        if (!node.isArray() || node.isEmpty()) return List.of();
        if (pluginRegistry != null) {
            List<Map<String, Object>> rawSteps = YAML.convertValue(
                    node, new TypeReference<>() {});
            return Walker.resolve(rawSteps, pluginRegistry);
        }
        List<ResolvedStep> result = new ArrayList<>();
        if (node.isArray()) {
            node.forEach(item -> {
                if (item.isObject()) {
                    String when = item.has("when") ? item.get("when").asText() : null;
                    Map<String, Object> decorators = when != null ? Map.of("when", when) : Map.of();
                    item.fields().forEachRemaining(e -> {
                        if (!"when".equals(e.getKey())) {
                            String stepType = e.getKey();
                            Map<String, Object> params = nodeToMap(e.getValue());
                            result.add(new ResolvedStep.PluginStep(
                                    stepType, stepType, Map.copyOf(params), decorators));
                        }
                    });
                }
            });
        }
        return result;
    }

    private Map<String, Object> parseMetadata(JsonNode root) {
        Map<String, Object> metadata = new HashMap<>();
        if (root.has("effect")) metadata.put("effect", nodeToObject(root.get("effect")));
        if (root.has("cost")) metadata.put("cost", root.get("cost").doubleValue());
        if (root.has("benefit")) metadata.put("benefit", root.get("benefit").doubleValue());
        if (root.has("fault-policy")) metadata.put("fault-policy", nodeToObject(root.get("fault-policy")));
        return metadata.isEmpty() ? Map.of() : metadata;
    }

    private static String requireField(JsonNode root, String field) {
        if (!root.has(field)) {
            throw new IllegalArgumentException("Missing required field: " + field);
        }
        return root.get(field).asText();
    }

    private static String textOrDefault(JsonNode root, String field, String defaultValue) {
        return root.has(field) ? root.get(field).asText() : defaultValue;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> nodeToMap(JsonNode node) {
        return YAML.convertValue(node, Map.class);
    }

    private Object nodeToObject(JsonNode node) {
        if (node.isTextual()) return node.asText();
        if (node.isNumber()) return node.numberValue();
        if (node.isBoolean()) return node.booleanValue();
        return nodeToMap(node);
    }
}
