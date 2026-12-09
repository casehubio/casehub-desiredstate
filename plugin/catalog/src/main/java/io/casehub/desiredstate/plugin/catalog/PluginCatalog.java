package io.casehub.desiredstate.plugin.catalog;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.Instant;
import java.util.List;

public record PluginCatalog(
    @JsonProperty("catalogVersion") int catalogVersion,
    @JsonProperty("generatedAt") Instant generatedAt,
    @JsonProperty("runtimeVersion") String runtimeVersion,
    @JsonProperty("entries") List<CatalogEntry> entries
) {}
