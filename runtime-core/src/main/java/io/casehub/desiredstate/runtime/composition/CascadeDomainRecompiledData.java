package io.casehub.desiredstate.runtime.composition;

import java.util.Set;

public record CascadeDomainRecompiledData(
    String tenancyId,
    String triggerDomainId,
    String recompiledDomainId,
    Set<String> addedTypes,
    Set<String> removedTypes,
    boolean recompilerReturnedResult,
    boolean providesChanged
) {}
