package io.casehub.desiredstate.runtime.composition;

import io.casehub.desiredstate.api.ActualState;
import io.casehub.desiredstate.api.DesiredStateGraph;
import io.casehub.desiredstate.api.DomainId;
import io.casehub.desiredstate.api.NodeType;

import java.util.Map;
import java.util.Objects;
import java.util.Set;

public record CascadeContext(
    Set<NodeType> addedTypes,
    Set<NodeType> removedTypes,
    Map<DomainId, ProvidesChange> upstreamChanges,
    DesiredStateGraph currentDomainGraph,
    ActualState actual,
    String tenancyId
) {
    public CascadeContext {
        Objects.requireNonNull(addedTypes);
        Objects.requireNonNull(removedTypes);
        upstreamChanges = Map.copyOf(upstreamChanges);
        Objects.requireNonNull(currentDomainGraph);
        Objects.requireNonNull(actual);
        Objects.requireNonNull(tenancyId);
    }
}
