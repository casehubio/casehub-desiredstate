package io.casehub.desiredstate.plugin.catalog;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

public record PluginProvides(
    @JsonProperty("types") List<String> types,
    @JsonProperty("primitives") List<String> primitives
) {}
