package io.casehub.desiredstate.runtime.composition;

import java.util.List;

public record CascadeCompletedData(
    String tenancyId,
    String triggerDomainId,
    List<String> recompiledDomains,
    boolean failedFast,
    String failureReason
) {}
