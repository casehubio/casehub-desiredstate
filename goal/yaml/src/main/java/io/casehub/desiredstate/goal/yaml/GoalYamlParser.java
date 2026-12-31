package io.casehub.desiredstate.goal.yaml;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import io.casehub.desiredstate.api.HumanGating;
import io.casehub.desiredstate.goal.ConditionProbe;
import io.casehub.desiredstate.goal.ConsumedOutput;
import io.casehub.desiredstate.goal.GoalDefinition;
import io.casehub.desiredstate.goal.GoalOutput;
import io.casehub.desiredstate.goal.GoalRequirement;
import io.casehub.desiredstate.goal.ImpactKind;
import io.casehub.yaml.core.annotation.Annotation;
import io.casehub.yaml.core.annotation.AnnotationArg;
import io.casehub.yaml.core.annotation.AnnotationExtractor;
import io.casehub.yaml.core.annotation.AnnotationMap;
import io.casehub.yaml.plugin.api.PluginRegistry;
import io.casehub.yaml.step.catalog.ResolvedStep;
import io.casehub.yaml.step.catalog.Walker;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

public class GoalYamlParser {

    private static final ObjectMapper YAML = new ObjectMapper(new YAMLFactory());
    private static final Pattern      DOC_SEPARATOR = Pattern.compile("(?m)^---\\s*$");


    private final PluginRegistry pluginRegistry;

    public GoalYamlParser() {
        this(null);
    }

    public GoalYamlParser(PluginRegistry pluginRegistry) {
        this.pluginRegistry = pluginRegistry;
    }

    public GoalParseResult parse(String yamlContent) throws IOException {
        String        content             = stripFrontMatter(yamlContent);
        JsonNode      root                = YAML.readTree(content);
        AnnotationMap documentAnnotations = AnnotationExtractor.extract(content);
        return parseNode(root, content, documentAnnotations);
    }

    public GoalParseResult parse(InputStream input) throws IOException {
        byte[] bytes       = input.readAllBytes();
        String yamlContent = new String(bytes, java.nio.charset.StandardCharsets.UTF_8);
        return parse(yamlContent);
    }

    public List<GoalDefinition> parseAll(String yamlContent) throws IOException {
        String               stripped  = stripFrontMatter(yamlContent);
        String[]             documents = DOC_SEPARATOR.split(stripped);
        List<GoalDefinition> goals     = new ArrayList<>();
        for (String doc : documents) {
            String trimmed = doc.trim();
            if (trimmed.isEmpty()) {continue;}
            JsonNode node = YAML.readTree(trimmed);
            if (node == null || node.isMissingNode()) {continue;}
            AnnotationMap annotations = AnnotationExtractor.extract(trimmed);
            goals.add(parseNode(node, trimmed, annotations).goal());
        }
        return goals;
    }

    static String stripFrontMatter(String yamlContent) {
        String[] parts = DOC_SEPARATOR.split(yamlContent, 2);
        if (parts.length < 2) {return yamlContent;}
        String firstSection = parts[0].trim();
        if (firstSection.contains("playbook:") || firstSection.contains("schema:")) {
            return parts[1];
        }
        return yamlContent;
    }


    private GoalParseResult parseNode(JsonNode root, String rawYaml, AnnotationMap documentAnnotations) {
        String name        = resolveGoalName(root, documentAnnotations);
        String description = resolveDescription(root, documentAnnotations);
        int    priority    = resolvePriority(root, documentAnnotations);
        String forEach     = textOrDefault(root, "for-each", null);

        Set<String>           provides      = resolveProvides(root, documentAnnotations);
        List<GoalRequirement> requires      = resolveRequires(root, documentAnnotations);
        List<ConditionProbe>  satisfiedWhen = parseSatisfiedWhen(root);

        String achieveSection = extractAchieveSection(rawYaml);
        AnnotationMap stepAnnotations = achieveSection != null
                                        ? AnnotationExtractor.extractSection(achieveSection)
                                        : AnnotationMap.empty();
        List<ResolvedStep> achieve = parseAchieve(root, stepAnnotations);

        String rollbackSection = extractRollbackSection(rawYaml);
        AnnotationMap rollbackAnnotations = rollbackSection != null
                                             ? AnnotationExtractor.extractSection(rollbackSection)
                                             : AnnotationMap.empty();
        List<ResolvedStep> rollback = parseRollback(root, rollbackAnnotations);

        Map<String, Object>  metadata    = parseMetadata(documentAnnotations);
        HumanGating          humanGating = parseHumanGating(documentAnnotations);
        List<GoalOutput>     outputs     = resolveOutputs(documentAnnotations);

        GoalDefinition goal = new GoalDefinition(name, description, provides, requires,
                                                 satisfiedWhen, achieve, metadata, priority, forEach, humanGating, outputs, rollback);
        return new GoalParseResult(goal, documentAnnotations);
    }

    private String resolveGoalName(JsonNode root, AnnotationMap annotations) {
        return annotations.forDocument("goal")
                          .map(a -> a.stringArg(0))
                          .orElseThrow(() -> new IllegalArgumentException(
                                  "Missing #@goal(name) annotation. Goal files must use '#@goal(name)' annotation, "
                                  + "not 'goal:' YAML key. See docs/specs/goal-playbook-unification for the required format."));
    }

    private String resolveDescription(JsonNode root, AnnotationMap annotations) {
        return annotations.forDocument("description")
                          .map(a -> a.stringArg(0))
                          .orElseGet(() -> textOrDefault(root, "description", ""));
    }

    private int resolvePriority(JsonNode root, AnnotationMap annotations) {
        return annotations.forDocument("priority")
                          .map(a -> Integer.parseInt(a.stringArg(0)))
                          .orElseGet(() -> root.has("priority") ? root.get("priority").asInt() : 0);
    }

    private Set<String> resolveProvides(JsonNode root, AnnotationMap annotations) {
        var annotation = annotations.forDocument("provides");
        if (annotation.isPresent()) {
            Set<String> result = new HashSet<>();
            for (AnnotationArg arg : annotation.get().args()) {
                if (arg instanceof AnnotationArg.Positional p) {
                    result.add(p.value());
                } else if (arg instanceof AnnotationArg.Named n) {
                    result.add(n.name() + ":" + n.value());
                }
            }
            return result;
        }
        return parseProvides(root);
    }

    private List<GoalOutput> resolveOutputs(AnnotationMap annotations) {
        var annotation = annotations.forDocument("outputs");
        if (annotation.isEmpty()) return List.of();
        List<GoalOutput> result = new ArrayList<>();
        for (AnnotationArg arg : annotation.get().args()) {
            if (arg instanceof AnnotationArg.Positional p) {
                result.add(new GoalOutput(p.value()));
            }
        }
        return result;
    }

    private List<GoalRequirement> resolveRequires(JsonNode root, AnnotationMap annotations) {
        var annotation = annotations.forDocument("requires");
        if (annotation.isPresent()) {
            List<GoalRequirement>  result   = new ArrayList<>();
            List<AnnotationArg>    args     = annotation.get().args();
            String                 capName  = null;
            String                 capSub   = null;
            String                 resType  = null;
            List<ConsumedOutput>   consumes = new ArrayList<>();
            for (AnnotationArg arg : args) {
                if (arg instanceof AnnotationArg.Positional p) {
                    result.add(GoalRequirement.named(p.value()));
                } else if (arg instanceof AnnotationArg.Named n) {
                    if ("capability".equals(n.name())) {capName = n.value();}
                    else if ("sub".equals(n.name())) {capSub = n.value();}
                    else if ("resource".equals(n.name())) {resType = n.value();}
                } else if (arg instanceof AnnotationArg.NamedMap m && "consumes".equals(m.name())) {
                    for (var entry : m.values().entrySet()) {
                        consumes.add(new ConsumedOutput(entry.getKey(),
                                ImpactKind.valueOf(entry.getValue())));
                    }
                }
            }
            if (capName != null) {
                result.add(GoalRequirement.capability(capName, capSub, consumes));
            } else if (resType != null) {
                result.add(GoalRequirement.resource(resType, consumes));
            } else if (!consumes.isEmpty() && !result.isEmpty()) {
                GoalRequirement last = result.removeLast();
                if (last instanceof GoalRequirement.Named named) {
                    result.add(GoalRequirement.named(named.goalName(), consumes));
                }
            }
            return result;
        }
        return parseRequires(root);
    }


    private Set<String> parseProvides(JsonNode root) {
        if (!root.has("provides")) {return Set.of();}
        JsonNode    node   = root.get("provides");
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
        if (!root.has("requires")) {return List.of();}
        JsonNode              node   = root.get("requires");
        List<GoalRequirement> result = new ArrayList<>();
        if (node.isArray()) {
            node.forEach(item -> {
                if (item.isTextual()) {
                    result.add(GoalRequirement.named(item.asText()));
                } else if (item.isObject() && item.has("capability")) {
                    String cap = item.get("capability").asText();
                    String sub = item.has("sub") ? item.get("sub").asText() : null;
                    result.add(GoalRequirement.capability(cap, sub));
                } else if (item.isObject() && item.has("resource")) {
                    result.add(GoalRequirement.resource(item.get("resource").asText()));
                }
            });
        } else if (node.isTextual()) {
            result.add(GoalRequirement.named(node.asText()));
        }
        return result;
    }

    private List<ConditionProbe> parseSatisfiedWhen(JsonNode root) {
        if (!root.has("satisfied-when")) {return List.of();}
        JsonNode             node   = root.get("satisfied-when");
        List<ConditionProbe> result = new ArrayList<>();
        if (node.isArray()) {
            node.forEach(item -> {
                if (item.isObject()) {
                    item.fields().forEachRemaining(e -> {
                        String              stepType = e.getKey();
                        Map<String, Object> params   = nodeToMap(e.getValue());
                        result.add(ConditionProbe.of(stepType, params));
                    });
                }
            });
        }
        return result;
    }

    private List<ResolvedStep> parseAchieve(JsonNode root, AnnotationMap stepAnnotations) {
        if (!root.has("achieve")) {return List.of();}
        JsonNode node = root.get("achieve");
        if (!node.isArray() || node.isEmpty()) {return List.of();}
        if (pluginRegistry != null) {
            List<Map<String, Object>> rawSteps = YAML.convertValue(
                    node, new TypeReference<>() {});
            return Walker.resolve(rawSteps, pluginRegistry, stepAnnotations);
        }
        List<ResolvedStep> result = new ArrayList<>();
        if (node.isArray()) {
            node.forEach(item -> {
                if (item.isObject()) {
                    String              when       = item.has("when") ? item.get("when").asText() : null;
                    Map<String, Object> decorators = when != null ? Map.of("when", when) : Map.of();
                    item.fields().forEachRemaining(e -> {
                        if (!"when".equals(e.getKey())) {
                            String              stepType = e.getKey();
                            Map<String, Object> params   = nodeToMap(e.getValue());
                            result.add(new ResolvedStep.PluginStep(
                                    stepType, stepType, Map.copyOf(params), decorators));
                        }
                    });
                }
            });
        }
        return result;
    }

    private List<ResolvedStep> parseRollback(JsonNode root, AnnotationMap stepAnnotations) {
        if (!root.has("rollback")) {return List.of();}
        JsonNode node = root.get("rollback");
        if (!node.isArray() || node.isEmpty()) {return List.of();}
        if (pluginRegistry != null) {
            List<Map<String, Object>> rawSteps = YAML.convertValue(
                    node, new TypeReference<>() {});
            return Walker.resolve(rawSteps, pluginRegistry, stepAnnotations);
        }
        List<ResolvedStep> result = new ArrayList<>();
        if (node.isArray()) {
            node.forEach(item -> {
                if (item.isObject()) {
                    String              when       = item.has("when") ? item.get("when").asText() : null;
                    Map<String, Object> decorators = when != null ? Map.of("when", when) : Map.of();
                    item.fields().forEachRemaining(e -> {
                        if (!"when".equals(e.getKey())) {
                            String              stepType = e.getKey();
                            Map<String, Object> params   = nodeToMap(e.getValue());
                            result.add(new ResolvedStep.PluginStep(
                                    stepType, stepType, Map.copyOf(params), decorators));
                        }
                    });
                }
            });
        }
        return result;
    }

    private Map<String, Object> parseMetadata(AnnotationMap annotations) {
        Map<String, Object> metadata = new HashMap<>();
        annotations.forDocument("cost").ifPresent(a ->
                                                          metadata.put("cost", Double.parseDouble(a.stringArg(0))));
        annotations.forDocument("benefit").ifPresent(a ->
                                                             metadata.put("benefit", Double.parseDouble(a.stringArg(0))));
        annotations.forDocument("effect").ifPresent(a ->
                                                            metadata.put("effect", annotationArgsToStateMap(a)));
        annotations.forDocument("precondition").ifPresent(a ->
                                                                  metadata.put("precondition", annotationArgsToStateMap(a)));
        annotations.forDocument("on-failure").ifPresent(a ->
                                                                metadata.put("fault-policy", a.stringArg(0)));
        return metadata.isEmpty() ? Map.of() : metadata;
    }

    private HumanGating parseHumanGating(AnnotationMap annotations) {
        return annotations.forDocument("approval-required").isPresent()
               ? HumanGating.PROVISION_ONLY
               : HumanGating.NONE;
    }

    static String extractAchieveSection(String rawYaml) {
        String[] lines         = rawYaml.split("\n");
        int      achieveStart  = -1;
        int      achieveIndent = -1;
        for (int i = 0; i < lines.length; i++) {
            String trimmed = lines[i].stripLeading();
            if (trimmed.startsWith("achieve:")) {
                achieveStart  = i + 1;
                achieveIndent = lines[i].length() - trimmed.length();
                break;
            }
        }
        if (achieveStart < 0) {return null;}
        StringBuilder sb = new StringBuilder();
        for (int i = achieveStart; i < lines.length; i++) {
            String line = lines[i];
            if (line.isBlank() || line.stripLeading().startsWith("#")) {
                sb.append(line).append('\n');
                continue;
            }
            int indent = line.length() - line.stripLeading().length();
            if (indent <= achieveIndent) {break;}
            sb.append(line).append('\n');
        }
        return sb.isEmpty() ? null : sb.toString();
    }

    static String extractRollbackSection(String rawYaml) {
        String[] lines          = rawYaml.split("\n");
        int      rollbackStart  = -1;
        int      rollbackIndent = -1;
        for (int i = 0; i < lines.length; i++) {
            String trimmed = lines[i].stripLeading();
            if (trimmed.startsWith("rollback:")) {
                rollbackStart  = i + 1;
                rollbackIndent = lines[i].length() - trimmed.length();
                break;
            }
        }
        if (rollbackStart < 0) {return null;}
        StringBuilder sb = new StringBuilder();
        for (int i = rollbackStart; i < lines.length; i++) {
            String line = lines[i];
            if (line.isBlank() || line.stripLeading().startsWith("#")) {
                sb.append(line).append('\n');
                continue;
            }
            int indent = line.length() - line.stripLeading().length();
            if (indent <= rollbackIndent) {break;}
            sb.append(line).append('\n');
        }
        return sb.isEmpty() ? null : sb.toString();
    }

    private Map<String, Boolean> annotationArgsToStateMap(Annotation annotation) {
        Map<String, Boolean> result = new HashMap<>();
        for (AnnotationArg arg : annotation.args()) {
            if (arg instanceof AnnotationArg.Named named) {
                result.put(named.name(), parseBooleanValue(named.value()));
            } else if (arg instanceof AnnotationArg.Positional positional) {
                String val = positional.value();
                if (val.contains("=")) {
                    String[] parts = val.split("=", 2);
                    result.put(parts[0], parseBooleanValue(parts[1]));
                } else {
                    result.put(val, true);
                }
            }
        }
        return result;
    }

    private boolean parseBooleanValue(String value) {
        return switch (value.toLowerCase()) {
            case "false", "absent", "no", "0" -> false;
            default -> true;
        };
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
}
