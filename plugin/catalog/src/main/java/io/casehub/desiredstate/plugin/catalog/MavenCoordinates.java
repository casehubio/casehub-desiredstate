package io.casehub.desiredstate.plugin.catalog;

import com.fasterxml.jackson.annotation.JsonProperty;

public record MavenCoordinates(
    @JsonProperty("groupId") String groupId,
    @JsonProperty("artifactId") String artifactId,
    @JsonProperty("version") String version
) {}
