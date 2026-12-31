package io.casehub.desiredstate.plugin.model;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.casehub.desiredstate.plugin.api.PluginFieldDef;
import io.casehub.desiredstate.plugin.api.PluginSpecSchema;
import io.casehub.yaml.core.annotation.AnnotationExtractor;
import io.casehub.yaml.core.annotation.AnnotationMap;
import io.casehub.yaml.jackson.YamlMappers;
import io.casehub.yaml.plugin.api.PluginRegistry;
import io.casehub.yaml.step.catalog.ResolvedStep;
import io.casehub.yaml.step.catalog.Walker;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

public class PluginParser {

    private static final ObjectMapper YAML_MAPPER = YamlMappers.create();

    private static final Set<String> DECORATOR_KEYS =
            Set.of("result", "when", "on-error", "retry", "loop", "deadline");

    private static final Set<String> LEGACY_STEP_DIRECTIVES =
            Set.of("result", "when", "on-error", "max-retries", "backoff");

    public static PluginModel parse(InputStream yaml) throws IOException {
        return parse(yaml, null);
    }

    public static PluginModel parse(InputStream yaml, PluginRegistry registry) throws IOException {
        String rawYaml = new String(yaml.readAllBytes(), StandardCharsets.UTF_8);
        return parse(rawYaml, registry);
    }

    public static PluginModel parse(String rawYaml, PluginRegistry registry) throws IOException {
        JsonNode root = YAML_MAPPER.readTree(rawYaml);

        requireSection(root, "plugin");
        requireSection(root, "spec");
        requireSection(root, "actual-state");
        requireSection(root, "provisioner");
        requireSection(root, "cbr");
        requireSection(root, "ras");

        AnnotationMap actualStateAnnotations = extractSectionAnnotations(rawYaml, "actual-state", "steps");
        AnnotationMap provisionAnnotations   = extractNestedSectionAnnotations(rawYaml, "provisioner", "provision", "steps");
        AnnotationMap deprovisionAnnotations = extractNestedSectionAnnotations(rawYaml, "provisioner", "deprovision", "steps");
        AnnotationMap suspendAnnotations     = extractNestedSectionAnnotations(rawYaml, "provisioner", "suspend", "steps");
        AnnotationMap resumeAnnotations      = extractNestedSectionAnnotations(rawYaml, "provisioner", "resume", "steps");

        return new PluginModel(
                parseHeader(root.get("plugin")),
                parseSpecSchema(root.get("spec")),
                parseSteps(root.path("actual-state").path("steps"), registry, actualStateAnnotations),
                parseProvisioner(root.get("provisioner"), registry,
                                 provisionAnnotations, deprovisionAnnotations, suspendAnnotations, resumeAnnotations),
                parseFaultPolicies(root.path("fault-policy")),
                parseCbr(root.get("cbr")),
                parseRas(root.get("ras"))
        );
    }


    private static PluginHeader parseHeader(JsonNode node) {
        String type = requireText(node, "type", "plugin.type");

        JsonNode versionNode = node.get("version");
        String   version;
        if (versionNode != null && versionNode.isNumber()) {
            version = versionNode.asInt() + ".0.0";
        } else if (versionNode != null && versionNode.isTextual()) {
            version = versionNode.asText();
        } else {
            version = "1.0.0";
        }

        String resyncInterval = textOrNull(node, "resyncInterval");
        String description    = textOrNull(node, "description");

        Map<String, PluginAuthStanza> auth     = new LinkedHashMap<>();
        JsonNode                      authNode = node.get("auth");
        if (authNode != null && authNode.isObject()) {
            authNode.fields().forEachRemaining(e -> {
                String credentialRef = requireText(e.getValue(), "credentialRef",
                                                   "plugin.auth." + e.getKey() + ".credentialRef");
                auth.put(e.getKey(), new PluginAuthStanza(credentialRef));
            });
        }

        io.casehub.plugin.manifest.PluginCapabilities capabilities = parseCapabilities(node.get("capabilities"));
        return new PluginHeader(type, version, resyncInterval, Map.copyOf(auth),
                                description, capabilities);
    }

    private static io.casehub.plugin.manifest.PluginCapabilities parseCapabilities(JsonNode node) {
        if (node == null || node.isMissingNode()) {
            return io.casehub.plugin.manifest.PluginCapabilities.NONE;
        }
        List<io.casehub.plugin.manifest.Capability> provides = parseCapabilityList(node.get("provides"));
        List<io.casehub.plugin.manifest.Capability> requires = parseCapabilityList(node.get("requires"));
        return new io.casehub.plugin.manifest.PluginCapabilities(provides, requires);
    }

    private static List<io.casehub.plugin.manifest.Capability> parseCapabilityList(JsonNode node) {
        if (node == null || !node.isArray()) {
            return List.of();
        }
        List<io.casehub.plugin.manifest.Capability> caps = new java.util.ArrayList<>();
        for (JsonNode item : node) {
            String namespace = requireText(item, "namespace", "capability.namespace");
            String name = requireText(item, "name", "capability.name");
            String constraint = textOrNull(item, "constraint");
            caps.add(new io.casehub.plugin.manifest.Capability(namespace, name, constraint));
        }
        return List.copyOf(caps);
    }


    private static PluginSpecSchema parseSpecSchema(JsonNode node) {
        JsonNode fieldsNode = node.get("fields");
        if (fieldsNode == null || !fieldsNode.isObject()) {
            throw new PluginParseException("spec.fields is required");
        }
        Map<String, PluginFieldDef> fields = new LinkedHashMap<>();
        fieldsNode.fields().forEachRemaining(e ->
                                                     fields.put(e.getKey(), parseFieldDef(e.getValue())));
        return new PluginSpecSchema(Map.copyOf(fields));
    }

    private static PluginFieldDef parseFieldDef(JsonNode node) {
        return new PluginFieldDef(
                requireText(node, "type", "field.type"),
                node.path("required").asBoolean(false),
                toJavaValueOrNull(node.get("default")),
                textOrNull(node, "pattern"),
                intOrNull(node, "minLength"),
                intOrNull(node, "maxLength"),
                numberOrNull(node, "min"),
                numberOrNull(node, "max"),
                textListOrNull(node, "values"),
                textOrNull(node, "item-type"),
                textOrNull(node, "value-type"),
                intOrNull(node, "minItems"),
                intOrNull(node, "maxItems"),
                node.path("sensitive").asBoolean(false),
                node.path("deprecated").asBoolean(false)
        );
    }

    static List<ResolvedStep> parseSteps(JsonNode stepsNode, PluginRegistry registry) {
        return parseSteps(stepsNode, registry, AnnotationMap.empty());
    }

    static List<ResolvedStep> parseSteps(JsonNode stepsNode, PluginRegistry registry, AnnotationMap annotations) {
        if (stepsNode.isMissingNode() || !stepsNode.isArray() || stepsNode.isEmpty()) {
            return List.of();
        }
        if (registry != null) {
            List<Map<String, Object>> rawSteps = YAML_MAPPER.convertValue(
                    stepsNode, new TypeReference<>() {});
            return Walker.resolve(rawSteps, registry, annotations);
        }
        List<ResolvedStep> steps = new ArrayList<>();
        for (JsonNode stepNode : stepsNode) {
            Iterator<Map.Entry<String, JsonNode>> fields = stepNode.fields();
            if (!fields.hasNext()) {
                continue;
            }
            Map.Entry<String, JsonNode> entry         = fields.next();
            String                      primitiveName = entry.getKey();
            JsonNode                    paramsNode    = entry.getValue();

            Map<String, Object> parameters = new LinkedHashMap<>();
            Map<String, Object> decorators = new LinkedHashMap<>();

            if (paramsNode.isObject()) {
                paramsNode.fields().forEachRemaining(e -> {
                    if (!LEGACY_STEP_DIRECTIVES.contains(e.getKey())) {
                        parameters.put(e.getKey(), toJavaValue(e.getValue()));
                    }
                });

                buildLegacyDecorators(paramsNode, decorators);
            }

            while (fields.hasNext()) {
                Map.Entry<String, JsonNode> decorator = fields.next();
                if (DECORATOR_KEYS.contains(decorator.getKey())) {
                    decorators.put(decorator.getKey(), toJavaValue(decorator.getValue()));
                }
            }

            steps.add(new ResolvedStep.PluginStep(
                    primitiveName,
                    primitiveName,
                    Map.copyOf(parameters),
                    Map.copyOf(decorators)));
        }
        return List.copyOf(steps);
    }


    private static void buildLegacyDecorators(JsonNode paramsNode, Map<String, Object> decorators) {
        String resultName = textOrNull(paramsNode, "result");
        if (resultName != null) {
            decorators.put("result", resultName);
        }
        String when = textOrNull(paramsNode, "when");
        if (when != null) {
            decorators.put("when", when);
        }
        String onError = textOrNull(paramsNode, "on-error");
        if (onError != null) {
            decorators.put("on-error", onError);
        }
        int    maxRetries = paramsNode.path("max-retries").asInt(0);
        String backoff    = textOrNull(paramsNode, "backoff");
        if (maxRetries > 0 || backoff != null) {
            Map<String, Object> retry = new LinkedHashMap<>();
            if (maxRetries > 0) {retry.put("max", maxRetries);}
            if (backoff != null) {retry.put("backoff", backoff);}
            decorators.put("retry", retry);
        }
    }

    private static PluginProvisionerDef parseProvisioner(JsonNode node, PluginRegistry registry,
                                                         AnnotationMap provisionAnnotations, AnnotationMap deprovisionAnnotations,
                                                         AnnotationMap suspendAnnotations, AnnotationMap resumeAnnotations) {
        return new PluginProvisionerDef(
                parseSteps(node.path("provision").path("steps"), registry, provisionAnnotations),
                parseSteps(node.path("deprovision").path("steps"), registry, deprovisionAnnotations),
                parseSteps(node.path("suspend").path("steps"), registry, suspendAnnotations),
                parseSteps(node.path("resume").path("steps"), registry, resumeAnnotations)
        );
    }

    private static List<PluginFaultPolicyDef> parseFaultPolicies(JsonNode node) {
        if (node.isMissingNode() || !node.isArray()) {
            return List.of();
        }
        List<PluginFaultPolicyDef> policies = new ArrayList<>();
        for (JsonNode policyNode : node) {
            policies.add(parseFaultPolicy(policyNode));
        }
        return List.copyOf(policies);
    }

    private static PluginFaultPolicyDef parseFaultPolicy(JsonNode node) {
        List<PluginFaultPolicyDef.TierDef> tiers     = new ArrayList<>();
        JsonNode                           tiersNode = node.get("tiers");
        if (tiersNode != null && tiersNode.isArray()) {
            for (JsonNode tierNode : tiersNode) {
                JsonNode                           reviewNode    = tierNode.get("reviewNode");
                PluginFaultPolicyDef.ReviewNodeDef reviewNodeDef = null;
                if (reviewNode != null) {
                    reviewNodeDef = new PluginFaultPolicyDef.ReviewNodeDef(
                            textOrNull(reviewNode, "type"),
                            textOrNull(reviewNode, "humanGating"),
                            toMapOrNull(reviewNode.get("spec"))
                    );
                }
                tiers.add(new PluginFaultPolicyDef.TierDef(
                        tierNode.path("threshold").asInt(),
                        reviewNodeDef
                ));
            }
        }
        return new PluginFaultPolicyDef(
                textList(node, "faultTypes"),
                textList(node, "nodeTypes"),
                textList(node, "ignoreTypes"),
                textOrNull(node, "namespace"),
                List.copyOf(tiers)
        );
    }

    private static PluginCbrDef parseCbr(JsonNode node) {
        List<PluginCbrDef.Feature> features     = new ArrayList<>();
        JsonNode                   featuresNode = node.get("features");
        if (featuresNode != null && featuresNode.isArray()) {
            for (JsonNode f : featuresNode) {
                features.add(new PluginCbrDef.Feature(
                        textOrNull(f, "name"),
                        textOrNull(f, "source"),
                        textOrNull(f, "similarity"),
                        textOrNull(f, "transform")
                ));
            }
        }
        Map<String, String> outcomeSignals = new LinkedHashMap<>();
        JsonNode            signalsNode    = node.get("outcome-signals");
        if (signalsNode != null && signalsNode.isObject()) {
            signalsNode.fields().forEachRemaining(e ->
                                                          outcomeSignals.put(e.getKey(), e.getValue().asText()));
        }
        return new PluginCbrDef(List.copyOf(features), Map.copyOf(outcomeSignals));
    }

    private static PluginRasDef parseRas(JsonNode node) {
        List<PluginRasDef.Situation> situations = new ArrayList<>();
        JsonNode                     sitNode    = node.get("situations");
        if (sitNode != null && sitNode.isArray()) {
            for (JsonNode s : sitNode) {
                @SuppressWarnings("unchecked")
                Map<String, Object> chainMode = s.has("chain-mode")
                                                ? (Map<String, Object>) toJavaValue(s.get("chain-mode"))
                                                : Map.of();
                situations.add(new PluginRasDef.Situation(
                        textOrNull(s, "name"),
                        textList(s, "events"),
                        textOrNull(s, "correlation-window"),
                        chainMode,
                        textOrNull(s, "trigger"),
                        textOrNull(s, "trigger-mode"),
                        textOrNull(s, "correlation-key")
                ));
            }
        }
        return new PluginRasDef(List.copyOf(situations));
    }

    // --- helpers ---

    private static void requireSection(JsonNode root, String section) {
        if (!root.has(section)) {
            throw new PluginParseException("Required section '" + section + "' is missing");
        }
    }

    private static String requireText(JsonNode parent, String field, String path) {
        JsonNode node = parent.get(field);
        if (node == null || !node.isTextual()) {
            throw new PluginParseException("Required field '" + path + "' is missing or not a string");
        }
        return node.asText();
    }

    private static String textOrNull(JsonNode parent, String field) {
        JsonNode node = parent.get(field);
        return node != null && node.isTextual() ? node.asText() : null;
    }

    private static Integer intOrNull(JsonNode parent, String field) {
        JsonNode node = parent.get(field);
        return node != null && node.isNumber() ? node.asInt() : null;
    }

    private static Number numberOrNull(JsonNode parent, String field) {
        JsonNode node = parent.get(field);
        if (node == null || !node.isNumber()) {
            return null;
        }
        return node.numberValue();
    }

    private static List<String> textList(JsonNode parent, String field) {
        JsonNode node = parent.get(field);
        if (node == null || !node.isArray()) {
            return List.of();
        }
        List<String> result = new ArrayList<>();
        for (JsonNode item : node) {
            result.add(item.asText());
        }
        return List.copyOf(result);
    }

    private static List<String> textListOrNull(JsonNode parent, String field) {
        JsonNode node = parent.get(field);
        if (node == null || !node.isArray()) {
            return null;
        }
        List<String> result = new ArrayList<>();
        for (JsonNode item : node) {
            result.add(item.asText());
        }
        return List.copyOf(result);
    }

    private static Object toJavaValue(JsonNode node) {
        return YAML_MAPPER.convertValue(node, Object.class);
    }

    private static Object toJavaValueOrNull(JsonNode node) {
        if (node == null || node.isNull()) {
            return null;
        }
        return toJavaValue(node);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> toMapOrNull(JsonNode node) {
        if (node == null || !node.isObject()) {
            return null;
        }
        return (Map<String, Object>) toJavaValue(node);
    }

    static AnnotationMap extractSectionAnnotations(String rawYaml, String sectionKey, String subsectionKey) {
        String sectionText = extractSectionText(rawYaml, sectionKey, subsectionKey);
        return sectionText != null ? AnnotationExtractor.extractSection(sectionText) : AnnotationMap.empty();
    }

    static AnnotationMap extractNestedSectionAnnotations(String rawYaml, String outerKey, String innerKey, String subsectionKey) {
        String outerText = extractSectionText(rawYaml, outerKey, null);
        if (outerText == null) {return AnnotationMap.empty();}
        String innerText = extractSectionText(outerText, innerKey, subsectionKey);
        return innerText != null ? AnnotationExtractor.extractSection(innerText) : AnnotationMap.empty();
    }

    static String extractSectionText(String rawYaml, String sectionKey, String subsectionKey) {
        String[] lines            = rawYaml.split("\n");
        String   targetKey        = subsectionKey != null ? subsectionKey : sectionKey;
        int      searchForSection = subsectionKey != null ? 0 : -1;
        int      sectionIndent    = -1;
        int      contentStart     = -1;
        int      contentIndent    = -1;

        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            if (line.isBlank()) {continue;}
            String trimmed = line.stripLeading();
            int    indent  = line.length() - trimmed.length();

            if (searchForSection == 0) {
                if (trimmed.startsWith(sectionKey + ":")) {
                    searchForSection = 1;
                    sectionIndent    = indent;
                }
                continue;
            }

            if (searchForSection == 1 && indent <= sectionIndent && !trimmed.startsWith("#")) {
                return null;
            }

            if (trimmed.startsWith(targetKey + ":")) {
                contentStart  = i + 1;
                contentIndent = indent;
                break;
            }
        }

        if (contentStart < 0) {return null;}

        StringBuilder sb = new StringBuilder();
        for (int i = contentStart; i < lines.length; i++) {
            String line = lines[i];
            if (line.isBlank() || line.stripLeading().startsWith("#")) {
                sb.append(line).append('\n');
                continue;
            }
            int indent = line.length() - line.stripLeading().length();
            if (indent <= contentIndent) {break;}
            sb.append(line).append('\n');
        }
        return sb.isEmpty() ? null : sb.toString();
    }
}
