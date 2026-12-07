package io.casehub.desiredstate.runtime.composition;

import io.casehub.desiredstate.api.ActualState;
import io.casehub.desiredstate.api.CompilationResult;
import io.casehub.desiredstate.api.CompletionCondition;
import io.casehub.desiredstate.api.DesiredNode;
import io.casehub.desiredstate.api.DesiredStateGraphFactory;
import io.casehub.desiredstate.api.DomainId;
import io.casehub.desiredstate.api.HumanGating;
import io.casehub.desiredstate.api.NodeId;
import io.casehub.desiredstate.api.NodeSpec;
import io.casehub.desiredstate.api.NodeStatus;
import io.casehub.desiredstate.api.NodeType;
import io.casehub.desiredstate.api.Phase;
import io.casehub.desiredstate.runtime.DefaultDesiredStateGraphFactory;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class CascadePhaseAdvancementTest {

    static final DesiredStateGraphFactory FACTORY = new DefaultDesiredStateGraphFactory();
    static final NodeType NS = NodeType.of("k8s-namespace");
    static final NodeType AGENT = NodeType.of("agent");
    static final NodeType MONITOR = NodeType.of("monitor");

    record TypedSpec(String n, NodeType t) implements NodeSpec {
        @Override public NodeType nodeType() { return t; }
    }

    DesiredNode node(String id, NodeType type) {
        return new DesiredNode(NodeId.of(id), new TypedSpec(id, type), HumanGating.NONE);
    }

    @Test void phaseAdvancement_newTypeProvided_cascadesToDownstream() {
        var engine = new CrossDomainCompositionEngine(FACTORY);

        var phase0Graph = FACTORY.empty().withNode(node("ns", NS));
        var phase1Graph = FACTORY.empty()
            .withNode(node("ns", NS))
            .withNode(node("mon", MONITOR));

        var lifecycle = CompilationResult.lifecycle(List.of(
            new Phase("setup", phase0Graph, CompletionCondition.allPresent()),
            new Phase("full", phase1Graph, CompletionCondition.allPresent())
        ));

        var deployGraph = FACTORY.empty().withNode(node("agent", AGENT));
        var cascadeCalled = new boolean[]{false};
        CascadeRecompiler cascade = (ctx, f) -> {
            cascadeCalled[0] = true;
            assertThat(ctx.addedTypes()).contains(MONITOR);
            return Optional.empty();
        };

        engine.registerDomain(DomainRegistration.builder(
                DomainId.of("infra"), lifecycle)
            .provides(Set.of(NS, MONITOR)).build());
        engine.registerDomain(DomainRegistration.builder(
                DomainId.of("deploy"), CompilationResult.single(deployGraph))
            .provides(Set.of(AGENT)).requires(Set.of(MONITOR))
            .cascadeRecompiler(cascade).build());
        engine.compose();
        engine.setTenantState("t1", engine.initTenantState());

        var state = engine.getTenantState("t1");
        assertThat(state.effectiveProvides().get(DomainId.of("infra")))
            .containsExactly(NS);

        ActualState allPresent = new ActualState(Map.of(
            NodeId.of("ns"), NodeStatus.PRESENT,
            NodeId.of("agent"), NodeStatus.PRESENT));

        engine.onReconciliationCycleCompleted("t1",
            engine.recompose("t1", state), allPresent);

        assertThat(cascadeCalled[0]).isTrue();
        var newState = engine.getTenantState("t1");
        assertThat(newState.effectiveProvides().get(DomainId.of("infra")))
            .containsExactlyInAnyOrder(NS, MONITOR);
    }

    @Test void phaseAdvancement_noTypeChange_noCascade() {
        var engine = new CrossDomainCompositionEngine(FACTORY);

        var phase0Graph = FACTORY.empty().withNode(node("ns", NS));
        var phase1Graph = FACTORY.empty().withNode(node("ns-v2", NS));

        var lifecycle = CompilationResult.lifecycle(List.of(
            new Phase("setup", phase0Graph, CompletionCondition.allPresent()),
            new Phase("full", phase1Graph, CompletionCondition.allPresent())
        ));

        var deployGraph = FACTORY.empty().withNode(node("agent", AGENT));
        var cascadeCalled = new boolean[]{false};
        CascadeRecompiler cascade = (ctx, f) -> {
            cascadeCalled[0] = true;
            return Optional.empty();
        };

        engine.registerDomain(DomainRegistration.builder(
                DomainId.of("infra"), lifecycle)
            .provides(Set.of(NS)).build());
        engine.registerDomain(DomainRegistration.builder(
                DomainId.of("deploy"), CompilationResult.single(deployGraph))
            .provides(Set.of(AGENT)).requires(Set.of(NS))
            .cascadeRecompiler(cascade).build());
        engine.compose();
        engine.setTenantState("t1", engine.initTenantState());

        ActualState allPresent = new ActualState(Map.of(
            NodeId.of("ns"), NodeStatus.PRESENT,
            NodeId.of("agent"), NodeStatus.PRESENT));

        engine.onReconciliationCycleCompleted("t1",
            engine.recompose("t1", engine.getTenantState("t1")), allPresent);

        assertThat(cascadeCalled[0]).isFalse();
    }
}
