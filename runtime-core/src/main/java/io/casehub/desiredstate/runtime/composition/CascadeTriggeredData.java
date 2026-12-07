package io.casehub.desiredstate.runtime.composition;

import java.util.Set;

public record CascadeTriggeredData(
    String tenancyId,
    String triggerDomainId,
    Set<String> addedTypes,
    Set<String> removedTypes,
    int affectedDomainCount
) {}
