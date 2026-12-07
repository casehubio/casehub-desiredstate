package io.casehub.desiredstate.runtime.composition;

import io.casehub.desiredstate.api.CompilationResult;
import io.casehub.desiredstate.api.DesiredNode;
import io.casehub.desiredstate.api.DesiredStateGraphFactory;
import io.casehub.desiredstate.api.DomainId;
import io.casehub.desiredstate.api.HumanGating;
import io.casehub.desiredstate.api.NodeId;
import io.casehub.desiredstate.api.NodeSpec;
import io.casehub.desiredstate.api.NodeType;
import io.casehub.desiredstate.runtime.DefaultDesiredStateGraphFactory;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class ProvidesChangeDetectionTest {

    static final DesiredStateGraphFactory FACTORY = new DefaultDesiredStateGraphFactory();
    static final NodeType NS = NodeType.of("k8s-namespace");
    static final NodeType MONITOR = NodeType.of("monitor");

    record NsSpec(String n) implements NodeSpec {
        @Override public NodeType nodeType() { return NS; }
    }

    record MonitorSpec(String n) implements NodeSpec {
        @Override public NodeType nodeType() { return MONITOR; }
    }

    @Test void initTenantState_setsEffectiveProvides() {
        var engine = new CrossDomainCompositionEngine(FACTORY);
        var graph = FACTORY.empty().withNode(
            new DesiredNode(NodeId.of("n1"), new NsSpec("x"), HumanGating.NONE));
        engine.registerDomain(DomainRegistration.builder(
                DomainId.of("infra"), CompilationResult.single(graph))
            .provides(Set.of(NS)).build());
        engine.compose();

        var state = engine.initTenantState();
        assertThat(state.effectiveProvides().get(DomainId.of("infra")))
            .containsExactly(NS);
    }

    @Test void detectProvidesChange_noChange() {
        var engine = new CrossDomainCompositionEngine(FACTORY);
        var graph = FACTORY.empty().withNode(
            new DesiredNode(NodeId.of("ns"), new NsSpec("x"), HumanGating.NONE));
        engine.registerDomain(DomainRegistration.builder(
                DomainId.of("infra"), CompilationResult.single(graph))
            .provides(Set.of(NS)).build());
        engine.compose();
        var state = engine.initTenantState();

        var change = engine.detectProvidesChange(DomainId.of("infra"), Set.of(NS), state);
        assertThat(change.isEmpty()).isTrue();
    }

    @Test void detectProvidesChange_addedType() {
        var engine = new CrossDomainCompositionEngine(FACTORY);
        var graph = FACTORY.empty().withNode(
            new DesiredNode(NodeId.of("ns"), new NsSpec("x"), HumanGating.NONE));
        engine.registerDomain(DomainRegistration.builder(
                DomainId.of("infra"), CompilationResult.single(graph))
            .provides(Set.of(NS)).build());
        engine.compose();
        var state = engine.initTenantState();

        var change = engine.detectProvidesChange(
            DomainId.of("infra"), Set.of(NS, MONITOR), state);
        assertThat(change.added()).containsExactly(MONITOR);
        assertThat(change.removed()).isEmpty();
    }

    @Test void detectProvidesChange_removedType() {
        var engine = new CrossDomainCompositionEngine(FACTORY);
        var graph = FACTORY.empty()
            .withNode(new DesiredNode(NodeId.of("ns"), new NsSpec("x"), HumanGating.NONE))
            .withNode(new DesiredNode(NodeId.of("mon"), new MonitorSpec("x"), HumanGating.NONE));
        engine.registerDomain(DomainRegistration.builder(
                DomainId.of("infra"), CompilationResult.single(graph))
            .provides(Set.of(NS, MONITOR)).build());
        engine.compose();
        var state = engine.initTenantState();

        var change = engine.detectProvidesChange(
            DomainId.of("infra"), Set.of(NS), state);
        assertThat(change.removed()).containsExactly(MONITOR);
        assertThat(change.added()).isEmpty();
    }

    @Test void withEffectiveProvides_updatesImmutably() {
        var engine = new CrossDomainCompositionEngine(FACTORY);
        var graph = FACTORY.empty().withNode(
            new DesiredNode(NodeId.of("ns"), new NsSpec("x"), HumanGating.NONE));
        engine.registerDomain(DomainRegistration.builder(
                DomainId.of("infra"), CompilationResult.single(graph))
            .provides(Set.of(NS)).build());
        engine.compose();
        var state = engine.initTenantState();

        var updated = state.withEffectiveProvides(
            DomainId.of("infra"), Set.of(NS, MONITOR));
        assertThat(updated.effectiveProvides().get(DomainId.of("infra")))
            .containsExactlyInAnyOrder(NS, MONITOR);
        assertThat(state.effectiveProvides().get(DomainId.of("infra")))
            .containsExactly(NS);
    }

    @Test void effectiveProvides_extractsTypesFromGraph() {
        var graph = FACTORY.empty()
            .withNode(new DesiredNode(NodeId.of("ns"), new NsSpec("x"), HumanGating.NONE))
            .withNode(new DesiredNode(NodeId.of("mon"), new MonitorSpec("x"), HumanGating.NONE));
        var types = CrossDomainCompositionEngine.effectiveProvides(graph);
        assertThat(types).containsExactlyInAnyOrder(NS, MONITOR);
    }
}
