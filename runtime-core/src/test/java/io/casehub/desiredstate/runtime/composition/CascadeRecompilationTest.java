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
import io.casehub.ras.api.ActiveSituation;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CascadeRecompilationTest {

    static final DesiredStateGraphFactory FACTORY = new DefaultDesiredStateGraphFactory();
    static final NodeType NS = NodeType.of("k8s-namespace");
    static final NodeType AGENT = NodeType.of("agent");
    static final NodeType MONITOR = NodeType.of("monitor");
    static final NodeType COMPLIANCE = NodeType.of("compliance");

    record TypedSpec(String n, NodeType t) implements NodeSpec {
        @Override public NodeType nodeType() { return t; }
    }

    CrossDomainCompositionEngine engine;
    ActiveSituation testSituation;

    @BeforeEach void setUp() {
        engine = new CrossDomainCompositionEngine(FACTORY);
        testSituation = new ActiveSituation("sit-1", "corr-1", "t1", 0.9,
            Map.of(), Instant.now(), Instant.now(), 1);
    }

    DesiredNode node(String id, NodeType type) {
        return new DesiredNode(NodeId.of(id), new TypedSpec(id, type), HumanGating.NONE);
    }

    @Test void noChange_noCascade() {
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

        engine.handleReplan("t1", new ActualState(Map.of()),
            testSituation, FACTORY);

        var state = engine.getTenantState("t1");
        assertThat(state.phases().get(DomainId.of("deploy")).currentGraph().nodes())
            .containsKey(NodeId.of("agent"));
    }

    @Test void removedType_cascadeRecompiler_invoked() {
        var infraGraph = FACTORY.empty().withNode(node("ns", NS));
        var deployGraph = FACTORY.empty().withNode(node("agent", AGENT));
        var adaptedDeploy = FACTORY.empty().withNode(node("agent-v2", AGENT));

        SituationRecompiler recompiler = (t, g, a, s, f) ->
            Optional.of(CompilationResult.single(FACTORY.empty()));

        var cascadeCalled = new boolean[]{false};
        CascadeRecompiler cascadeRecompiler = (ctx, f) -> {
            cascadeCalled[0] = true;
            assertThat(ctx.removedTypes()).contains(NS);
            return Optional.of(CompilationResult.single(adaptedDeploy));
        };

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

        engine.handleReplan("t1", new ActualState(Map.of()),
            testSituation, FACTORY);

        assertThat(cascadeCalled[0]).isTrue();
        var state = engine.getTenantState("t1");
        assertThat(state.phases().get(DomainId.of("deploy")).currentGraph().nodes())
            .containsKey(NodeId.of("agent-v2"));
    }

    @Test void removedType_noCascadeRecompiler_failFast() {
        var infraGraph = FACTORY.empty().withNode(node("ns", NS));
        var deployGraph = FACTORY.empty().withNode(node("agent", AGENT));

        SituationRecompiler recompiler = (t, g, a, s, f) ->
            Optional.of(CompilationResult.single(FACTORY.empty()));

        engine.registerDomain(DomainRegistration.builder(
                DomainId.of("infra"), CompilationResult.single(infraGraph))
            .provides(Set.of(NS))
            .situationRecompilers(List.of(recompiler)).build());
        engine.registerDomain(DomainRegistration.builder(
                DomainId.of("deploy"), CompilationResult.single(deployGraph))
            .provides(Set.of(AGENT)).requires(Set.of(NS)).build());
        engine.compose();
        engine.setTenantState("t1", engine.initTenantState());

        assertThatThrownBy(() ->
            engine.handleReplan("t1", new ActualState(Map.of()),
                testSituation, FACTORY))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("deploy")
            .hasMessageContaining("k8s-namespace")
            .hasMessageContaining("CascadeRecompiler");
    }

    @Test void transitiveCascade_propagatesThroughChain() {
        var infraGraph = FACTORY.empty().withNode(node("ns", NS));
        var deployGraph = FACTORY.empty().withNode(node("agent", AGENT));
        var complianceGraph = FACTORY.empty().withNode(node("comp", COMPLIANCE));

        SituationRecompiler recompiler = (t, g, a, s, f) ->
            Optional.of(CompilationResult.single(FACTORY.empty()));

        CascadeRecompiler deployCascade = (ctx, f) ->
            Optional.of(CompilationResult.single(FACTORY.empty()));

        var complianceCascadeCalled = new boolean[]{false};
        CascadeRecompiler complianceCascade = (ctx, f) -> {
            complianceCascadeCalled[0] = true;
            return Optional.empty();
        };

        engine.registerDomain(DomainRegistration.builder(
                DomainId.of("infra"), CompilationResult.single(infraGraph))
            .provides(Set.of(NS))
            .situationRecompilers(List.of(recompiler)).build());
        engine.registerDomain(DomainRegistration.builder(
                DomainId.of("deploy"), CompilationResult.single(deployGraph))
            .provides(Set.of(AGENT)).requires(Set.of(NS))
            .cascadeRecompiler(deployCascade).build());
        engine.registerDomain(DomainRegistration.builder(
                DomainId.of("compliance"), CompilationResult.single(complianceGraph))
            .provides(Set.of(COMPLIANCE)).requires(Set.of(AGENT))
            .cascadeRecompiler(complianceCascade).build());
        engine.compose();
        engine.setTenantState("t1", engine.initTenantState());

        engine.handleReplan("t1", new ActualState(Map.of()),
            testSituation, FACTORY);

        assertThat(complianceCascadeCalled[0]).isTrue();
    }

    @Test void noOpTermination_stopsWhenProvidesUnchanged() {
        var infraGraph = FACTORY.empty().withNode(node("ns", NS));
        var deployGraph = FACTORY.empty().withNode(node("agent", AGENT));
        var complianceGraph = FACTORY.empty().withNode(node("comp", COMPLIANCE));

        SituationRecompiler recompiler = (t, g, a, s, f) ->
            Optional.of(CompilationResult.single(FACTORY.empty()));

        CascadeRecompiler deployCascade = (ctx, f) ->
            Optional.of(CompilationResult.single(
                FACTORY.empty().withNode(node("agent-v2", AGENT))));

        var complianceCascadeCalled = new boolean[]{false};
        CascadeRecompiler complianceCascade = (ctx, f) -> {
            complianceCascadeCalled[0] = true;
            return Optional.empty();
        };

        engine.registerDomain(DomainRegistration.builder(
                DomainId.of("infra"), CompilationResult.single(infraGraph))
            .provides(Set.of(NS))
            .situationRecompilers(List.of(recompiler)).build());
        engine.registerDomain(DomainRegistration.builder(
                DomainId.of("deploy"), CompilationResult.single(deployGraph))
            .provides(Set.of(AGENT)).requires(Set.of(NS))
            .cascadeRecompiler(deployCascade).build());
        engine.registerDomain(DomainRegistration.builder(
                DomainId.of("compliance"), CompilationResult.single(complianceGraph))
            .provides(Set.of(COMPLIANCE)).requires(Set.of(AGENT))
            .cascadeRecompiler(complianceCascade).build());
        engine.compose();
        engine.setTenantState("t1", engine.initTenantState());

        engine.handleReplan("t1", new ActualState(Map.of()),
            testSituation, FACTORY);

        assertThat(complianceCascadeCalled[0]).isFalse();
    }

    @Test void cascadeRecompiler_returnsEmpty_noError() {
        var infraGraph = FACTORY.empty().withNode(node("ns", NS));
        var deployGraph = FACTORY.empty().withNode(node("agent", AGENT));

        SituationRecompiler recompiler = (t, g, a, s, f) ->
            Optional.of(CompilationResult.single(FACTORY.empty()));

        CascadeRecompiler cascadeRecompiler = (ctx, f) -> Optional.empty();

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

        assertThatCode(() ->
            engine.handleReplan("t1", new ActualState(Map.of()),
                testSituation, FACTORY))
            .doesNotThrowAnyException();
    }

    @Test void multipleDomains_bothCascaded() {
        var infraGraph = FACTORY.empty().withNode(node("ns", NS));
        var deployGraph = FACTORY.empty().withNode(node("agent", AGENT));
        var monitorGraph = FACTORY.empty().withNode(node("mon", MONITOR));

        SituationRecompiler recompiler = (t, g, a, s, f) ->
            Optional.of(CompilationResult.single(FACTORY.empty()));

        var deployCalled = new boolean[]{false};
        var monitorCalled = new boolean[]{false};
        CascadeRecompiler deployCascade = (ctx, f) -> {
            deployCalled[0] = true; return Optional.empty();
        };
        CascadeRecompiler monitorCascade = (ctx, f) -> {
            monitorCalled[0] = true; return Optional.empty();
        };

        engine.registerDomain(DomainRegistration.builder(
                DomainId.of("infra"), CompilationResult.single(infraGraph))
            .provides(Set.of(NS))
            .situationRecompilers(List.of(recompiler)).build());
        engine.registerDomain(DomainRegistration.builder(
                DomainId.of("deploy"), CompilationResult.single(deployGraph))
            .provides(Set.of(AGENT)).requires(Set.of(NS))
            .cascadeRecompiler(deployCascade).build());
        engine.registerDomain(DomainRegistration.builder(
                DomainId.of("monitor"), CompilationResult.single(monitorGraph))
            .provides(Set.of(MONITOR)).requires(Set.of(NS))
            .cascadeRecompiler(monitorCascade).build());
        engine.compose();
        engine.setTenantState("t1", engine.initTenantState());

        engine.handleReplan("t1", new ActualState(Map.of()),
            testSituation, FACTORY);

        assertThat(deployCalled[0]).isTrue();
        assertThat(monitorCalled[0]).isTrue();
    }

    @Test
    void diamondConvergence_aggregatesUpstreamChanges() {
        // A -> B, A -> C, B -> D, C -> D
        // A removes NS, cascade through B and C, D receives aggregated changes from both paths
        var aGraph = FACTORY.empty().withNode(node("ns", NS));
        var bGraph = FACTORY.empty().withNode(node("agent", AGENT));
        var cGraph = FACTORY.empty().withNode(node("mon", MONITOR));
        var dGraph = FACTORY.empty().withNode(node("comp", COMPLIANCE));

        SituationRecompiler recompiler = (t, g, a, s, f) ->
                                                 Optional.of(CompilationResult.single(FACTORY.empty()));

        // B cascade: removes AGENT (transitive)
        CascadeRecompiler bCascade = (ctx, f) ->
                                             Optional.of(CompilationResult.single(FACTORY.empty()));

        // C cascade: removes MONITOR (transitive)
        CascadeRecompiler cCascade = (ctx, f) ->
                                             Optional.of(CompilationResult.single(FACTORY.empty()));

        // D cascade: should receive both AGENT and MONITOR as removedTypes
        var dReceivedChanges = new java.util.concurrent.atomic.AtomicReference<CascadeContext>();
        CascadeRecompiler dCascade = (ctx, f) -> {
            dReceivedChanges.set(ctx);
            return Optional.empty();
        };

        engine.registerDomain(DomainRegistration.builder(
                                                        DomainId.of("a"), CompilationResult.single(aGraph))
                                                .provides(Set.of(NS))
                                                .situationRecompilers(List.of(recompiler)).build());
        engine.registerDomain(DomainRegistration.builder(
                                                        DomainId.of("b"), CompilationResult.single(bGraph))
                                                .provides(Set.of(AGENT)).requires(Set.of(NS))
                                                .cascadeRecompiler(bCascade).build());
        engine.registerDomain(DomainRegistration.builder(
                                                        DomainId.of("c"), CompilationResult.single(cGraph))
                                                .provides(Set.of(MONITOR)).requires(Set.of(NS))
                                                .cascadeRecompiler(cCascade).build());
        engine.registerDomain(DomainRegistration.builder(
                                                        DomainId.of("d"), CompilationResult.single(dGraph))
                                                .provides(Set.of(COMPLIANCE)).requires(Set.of(AGENT, MONITOR))
                                                .cascadeRecompiler(dCascade).build());
        engine.compose();
        engine.setTenantState("t1", engine.initTenantState());

        engine.handleReplan("t1", new ActualState(Map.of()),
                            testSituation, FACTORY);

        assertThat(dReceivedChanges.get()).isNotNull();
        assertThat(dReceivedChanges.get().removedTypes())
                .containsExactlyInAnyOrder(AGENT, MONITOR);
        assertThat(dReceivedChanges.get().upstreamChanges()).hasSize(2);
        assertThat(dReceivedChanges.get().upstreamChanges()).containsKey(DomainId.of("b"));
        assertThat(dReceivedChanges.get().upstreamChanges()).containsKey(DomainId.of("c"));
    }

    @Test
    void duplicateProvider_cascadeRecompilerIntroducesConflict_throwsError() {
        // Three domains: infra provides {NS}, deploy provides {AGENT} requires {NS},
        // monitor provides {MONITOR} requires {NS}.
        // infra's situation recompiler removes NS.
        // deploy's cascade recompiler adapts by introducing MONITOR — but monitor already provides it.
        var infraGraph   = FACTORY.empty().withNode(node("ns", NS));
        var deployGraph  = FACTORY.empty().withNode(node("agent", AGENT));
        var monitorGraph = FACTORY.empty().withNode(node("mon", MONITOR));

        SituationRecompiler recompiler = (t, g, a, s, f) ->
                                                 Optional.of(CompilationResult.single(FACTORY.empty()));

        CascadeRecompiler deployCascade = (ctx, f) ->
                                                  Optional.of(CompilationResult.single(
                                                          FACTORY.empty()
                                                                 .withNode(node("agent", AGENT))
                                                                 .withNode(node("mon-dup", MONITOR))));

        CascadeRecompiler monitorCascade = (ctx, f) -> Optional.empty();

        engine.registerDomain(DomainRegistration.builder(
                                                        DomainId.of("infra"), CompilationResult.single(infraGraph))
                                                .provides(Set.of(NS))
                                                .situationRecompilers(List.of(recompiler)).build());
        engine.registerDomain(DomainRegistration.builder(
                                                        DomainId.of("deploy"), CompilationResult.single(deployGraph))
                                                .provides(Set.of(AGENT)).requires(Set.of(NS))
                                                .cascadeRecompiler(deployCascade).build());
        engine.registerDomain(DomainRegistration.builder(
                                                        DomainId.of("monitor"), CompilationResult.single(monitorGraph))
                                                .provides(Set.of(MONITOR)).requires(Set.of(NS))
                                                .cascadeRecompiler(monitorCascade).build());
        engine.compose();
        engine.setTenantState("t1", engine.initTenantState());

        assertThatThrownBy(() ->
                                   engine.handleReplan("t1", new ActualState(Map.of()),
                                                       testSituation, FACTORY))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("deploy")
                .hasMessageContaining("monitor")
                .hasMessageContaining("duplicate");
    }
}
