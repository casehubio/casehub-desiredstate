package io.casehub.desiredstate.plugin.catalog;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

public record CatalogRequires(
    @JsonProperty("runtimeVersionRange") String runtimeVersionRange,
    @JsonProperty("primitives") List<String> primitives,
    @JsonProperty("types") List<String> types
) {}
