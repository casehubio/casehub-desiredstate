package io.casehub.desiredstate.runtime.composition;

import io.casehub.desiredstate.api.ActualState;
import io.casehub.desiredstate.api.CompilationResult;
import io.casehub.desiredstate.api.DesiredNode;
import io.casehub.desiredstate.api.DesiredStateGraphFactory;
import io.casehub.desiredstate.api.DomainId;
import io.casehub.desiredstate.api.HumanGating;
import io.casehub.desiredstate.api.NodeId;
import io.casehub.desiredstate.api.NodeSpec;
import io.casehub.desiredstate.api.NodeType;
import io.casehub.desiredstate.api.SituationRecompiler;
import io.casehub.desiredstate.runtime.DefaultDesiredStateGraphFactory;
import io.casehub.desiredstate.runtime.ReconciliationEventEmitter;
import io.casehub.ras.api.ActiveSituation;
import io.cloudevents.CloudEvent;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class CascadeEventTest {

    static final DesiredStateGraphFactory FACTORY = new DefaultDesiredStateGraphFactory();
    static final NodeType NS = NodeType.of("k8s-namespace");
    static final NodeType AGENT = NodeType.of("agent");

    record TypedSpec(String n, NodeType t) implements NodeSpec {
        @Override public NodeType nodeType() { return t; }
    }

    DesiredNode node(String id, NodeType type) {
        return new DesiredNode(NodeId.of(id), new TypedSpec(id, type), HumanGating.NONE);
    }

    @Test void cascadeEmitsTriggerAndCompletedEvents() {
        List<CloudEvent> events = new ArrayList<>();
        var emitter = new ReconciliationEventEmitter();
        var engine = new CrossDomainCompositionEngine(FACTORY, emitter, events::add);

        var infraGraph = FACTORY.empty().withNode(node("ns", NS));
        var deployGraph = FACTORY.empty().withNode(node("agent", AGENT));
        var adaptedDeploy = FACTORY.empty().withNode(node("agent-v2", AGENT));

        SituationRecompiler recompiler = (t, g, a, s, f) ->
            Optional.of(CompilationResult.single(FACTORY.empty()));

        CascadeRecompiler cascadeRecompiler = (ctx, f) ->
            Optional.of(CompilationResult.single(adaptedDeploy));

        engine.registerDomain(DomainRegistration.builder(
                DomainId.of("infra"), CompilationResult.single(infraGraph))
            .provides(Set.of(NS))
            .situationRecompilers(List.of(recompiler)).build());
        engine.registerDomain(DomainRegistration.builder(
                DomainId.of("deploy"), CompilationResult.single(deployGraph))
            .provides(Set.of(AGENT)).requires(Set.of(NS))
            .cascadeRecompiler(cascadeRecompiler).build());
        engine.compose();
        engine.setTenantState("t1", engine.initTenantState());

        var situation = new ActiveSituation("sit-1", "corr-1", "t1", 0.9,
            Map.of(), Instant.now(), Instant.now(), 1);
        engine.handleReplan("t1", new ActualState(Map.of()), situation, FACTORY);

        var types = events.stream().map(CloudEvent::getType).toList();
        assertThat(types).contains(
            "io.casehub.desiredstate.composition.cascade-triggered",
            "io.casehub.desiredstate.composition.cascade-domain-recompiled",
            "io.casehub.desiredstate.composition.cascade-completed");
    }

    @Test void noCascade_noEvents() {
        List<CloudEvent> events = new ArrayList<>();
        var emitter = new ReconciliationEventEmitter();
        var engine = new CrossDomainCompositionEngine(FACTORY, emitter, events::add);

        var infraGraph = FACTORY.empty().withNode(node("ns", NS));
        var deployGraph = FACTORY.empty().withNode(node("agent", AGENT));

        SituationRecompiler recompiler = (t, g, a, s, f) ->
            Optional.of(CompilationResult.single(g));

        engine.registerDomain(DomainRegistration.builder(
                DomainId.of("infra"), CompilationResult.single(infraGraph))
            .provides(Set.of(NS))
            .situationRecompilers(List.of(recompiler)).build());
        engine.registerDomain(DomainRegistration.builder(
                DomainId.of("deploy"), CompilationResult.single(deployGraph))
            .provides(Set.of(AGENT)).requires(Set.of(NS)).build());
        engine.compose();
        engine.setTenantState("t1", engine.initTenantState());

        var situation = new ActiveSituation("sit-1", "corr-1", "t1", 0.9,
            Map.of(), Instant.now(), Instant.now(), 1);
        engine.handleReplan("t1", new ActualState(Map.of()), situation, FACTORY);

        assertThat(events).isEmpty();
    }
}
