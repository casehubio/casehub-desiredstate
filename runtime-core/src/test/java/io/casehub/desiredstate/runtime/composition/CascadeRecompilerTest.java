package io.casehub.desiredstate.runtime.composition;

import io.casehub.desiredstate.api.CompilationResult;
import io.casehub.desiredstate.api.DomainId;
import io.casehub.desiredstate.api.NodeType;
import org.junit.jupiter.api.Test;

import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class CascadeRecompilerTest {


    static final io.casehub.desiredstate.api.DesiredStateGraphFactory FACTORY = new io.casehub.desiredstate.runtime.DefaultDesiredStateGraphFactory();
    static final NodeType NS = NodeType.of("k8s-namespace");

    @Test void providesChange_emptyWhenNoChanges() {
        var change = new ProvidesChange(DomainId.of("d"), Set.of(), Set.of());
        assertThat(change.isEmpty()).isTrue();
    }

    @Test void providesChange_notEmptyWhenAdded() {
        var change = new ProvidesChange(DomainId.of("d"), Set.of(NS), Set.of());
        assertThat(change.isEmpty()).isFalse();
    }

    @Test void providesChange_notEmptyWhenRemoved() {
        var change = new ProvidesChange(DomainId.of("d"), Set.of(), Set.of(NS));
        assertThat(change.isEmpty()).isFalse();
    }

    @Test void domainRegistration_cascadeRecompilerNullByDefault() {
        var reg = DomainRegistration.builder(
                DomainId.of("d"), CompilationResult.single(FACTORY.empty()))
            .provides(Set.of(NS)).build();
        assertThat(reg.cascadeRecompiler()).isNull();
    }

    @Test void domainRegistration_cascadeRecompilerSetViaBuilder() {
        CascadeRecompiler recompiler = (ctx, f) -> Optional.empty();
        var reg = DomainRegistration.builder(
                DomainId.of("d"), CompilationResult.single(FACTORY.empty()))
            .provides(Set.of(NS))
            .cascadeRecompiler(recompiler).build();
        assertThat(reg.cascadeRecompiler()).isSameAs(recompiler);
    }

    @Test void domainRegistration_sixArgConstructor_setsNullCascadeRecompiler() {
        var reg = new DomainRegistration(
            DomainId.of("d"), CompilationResult.single(FACTORY.empty()),
            Set.of(NS), Set.of(),
            io.casehub.desiredstate.api.CompletionCondition.allPresent(),
            java.util.List.of());
        assertThat(reg.cascadeRecompiler()).isNull();
    }
}
