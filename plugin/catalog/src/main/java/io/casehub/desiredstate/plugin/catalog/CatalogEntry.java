package io.casehub.desiredstate.plugin.catalog;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record CatalogEntry(
    @JsonProperty("kind") String kind,
    @JsonProperty("type") String type,
    @JsonProperty("version") String version,
    @JsonProperty("description") String description,
    @JsonProperty("deprecated") boolean deprecated,
    @JsonProperty("supersededBy") String supersededBy,
    @JsonProperty("maven") MavenCoordinates maven,
    @JsonProperty("requires") CatalogRequires requires,
    @JsonProperty("provides") PluginProvides provides
) {}
