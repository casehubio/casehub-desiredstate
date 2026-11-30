package io.casehub.desiredstate.plugin.runtime.primitives;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.casehub.yaml.plugin.api.Execute;
import io.casehub.yaml.plugin.api.Optional;
import io.casehub.yaml.plugin.api.Plugin;
import io.casehub.yaml.plugin.api.Required;
import io.casehub.yaml.plugin.api.Result;

import java.util.HashMap;
import java.util.Map;

@Plugin(value = "json-extract", capability = "desired-state",
        description = "Extract fields from JSON using dot-path expressions")
public record JsonExtractPlugin(
        @Required Object input,
        @Required Map<String, String> fields) {

    @Execute
    public Result run(ObjectMapper mapper) {
        try {
            JsonNode root;
            if (input instanceof String s) {
                root = mapper.readTree(s);
            } else {
                root = mapper.valueToTree(input);
            }
            Map<String, Object> extracted = new HashMap<>();
            for (var entry : fields.entrySet()) {
                JsonNode value = resolvePath(root, entry.getValue());
                if (value != null && !value.isMissingNode()) {
                    extracted.put(entry.getKey(), nodeToValue(value));
                }
            }
            return Result.of(extracted);
        } catch (Exception e) {
            return Result.failed("json-extract failed: " + e.getMessage());
        }
    }

    private static JsonNode resolvePath(JsonNode node, String path) {
        for (String segment : path.split("\\.")) {
            if (node == null || node.isMissingNode()) return null;
            try {
                int index = Integer.parseInt(segment);
                node = node.get(index);
            } catch (NumberFormatException e) {
                node = node.get(segment);
            }
        }
        return node;
    }

    private static Object nodeToValue(JsonNode node) {
        if (node.isTextual()) return node.asText();
        if (node.isNumber()) return node.numberValue();
        if (node.isBoolean()) return node.asBoolean();
        return node.toString();
    }
}
