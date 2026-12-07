package io.casehub.desiredstate.runtime.composition;

import io.casehub.desiredstate.api.DomainId;
import io.casehub.desiredstate.api.NodeType;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

record TenantCompositionState(
        Map<DomainId, DomainPhaseState> phases,
        Map<DomainId, Set<NodeType>> effectiveProvides
) {
    TenantCompositionState withPhase(DomainId id, DomainPhaseState newPhase) {
        var copy = new LinkedHashMap<>(phases);
        copy.put(id, newPhase);
        return new TenantCompositionState(Map.copyOf(copy), effectiveProvides);
    }

    TenantCompositionState withEffectiveProvides(DomainId id, Set<NodeType> provides) {
        var copy = new LinkedHashMap<>(effectiveProvides);
        copy.put(id, Set.copyOf(provides));
        return new TenantCompositionState(phases, Map.copyOf(copy));
    }
}
