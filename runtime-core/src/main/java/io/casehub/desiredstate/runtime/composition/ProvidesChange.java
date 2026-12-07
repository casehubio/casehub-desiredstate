package io.casehub.desiredstate.runtime.composition;

import io.casehub.desiredstate.api.DomainId;
import io.casehub.desiredstate.api.NodeType;

import java.util.Objects;
import java.util.Set;

public record ProvidesChange(
    DomainId domainId,
    Set<NodeType> added,
    Set<NodeType> removed
) {
    public ProvidesChange {
        Objects.requireNonNull(domainId);
        added = Set.copyOf(added);
        removed = Set.copyOf(removed);
    }

    public boolean isEmpty() { return added.isEmpty() && removed.isEmpty(); }
}
