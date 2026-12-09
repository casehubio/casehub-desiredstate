package io.casehub.desiredstate.runtime;

import io.casehub.desiredstate.api.ActualState;
import io.casehub.desiredstate.api.CompilationResult;
import io.casehub.desiredstate.api.CompletionCondition;
import io.casehub.desiredstate.api.DesiredNode;
import io.casehub.desiredstate.api.DesiredStateGraph;
import io.casehub.desiredstate.api.DesiredStateGraphFactory;
import io.casehub.desiredstate.api.DomainId;
import io.casehub.desiredstate.api.HumanGating;
import io.casehub.desiredstate.api.MergedEventSource;
import io.casehub.desiredstate.api.NodeId;
import io.casehub.desiredstate.api.NodeSpec;
import io.casehub.desiredstate.api.NodeType;
import io.casehub.desiredstate.api.SituationRecompiler;
import io.casehub.desiredstate.runtime.composition.CrossDomainCompositionEngine;
import io.casehub.desiredstate.runtime.composition.DomainRegistration;
import io.casehub.ras.api.ActiveSituation;
import io.casehub.ras.api.DetectionResult;
import io.casehub.ras.api.DetectionSignal;
import io.casehub.ras.api.SituationChangeEvent;
import io.casehub.ras.api.SituationContext;
import io.casehub.ras.api.SituationSource;
import io.smallrye.mutiny.Multi;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class SituationRecompilerDispatchComposedTest {

    private static final NodeType TYPE_A = NodeType.of("type-a");
    private static final NodeType TYPE_B = NodeType.of("type-b");
    private static final DomainId DOMAIN_A = DomainId.of("domain-a");
    private static final DomainId DOMAIN_B = DomainId.of("domain-b");

    private record TestSpec(String value) implements NodeSpec {
        @Override
        public NodeType nodeType() { return TYPE_A; }
    }

    private SituationRecompilerDispatchCore dispatch;
    private ReconciliationLoop loop;
    private LifecycleManager lifecycleManager;
    private CrossDomainCompositionEngine compositionEngine;
    private List<String> directRecompileCalls;
    private List<String> composedReplanCalls;
    private List<String> composedResolvedCalls;
    private List<String> directResolvedCalls;
    private DesiredStateGraph graphA;
    private DesiredStateGraph graphB;
    private List<ActiveSituation> activeSituations;

    @BeforeEach
    void setUp() {
        directRecompileCalls = new ArrayList<>();
        composedReplanCalls = new ArrayList<>();
        composedResolvedCalls = new ArrayList<>();
        directResolvedCalls = new ArrayList<>();
        activeSituations = new ArrayList<>();

        DesiredStateGraphFactory graphFactory = new DefaultDesiredStateGraphFactory();

        graphA = graphFactory.of(
                List.of(new DesiredNode(NodeId.of("a1"), new TestSpec("a1"), HumanGating.NONE)),
                List.of());
        graphB = graphFactory.of(
                List.of(new DesiredNode(NodeId.of("b1"),
                        new NodeSpec() { public NodeType nodeType() { return TYPE_B; } },
                        HumanGating.NONE)),
                List.of());

        SituationRecompiler domainRecompiler = new SituationRecompiler() {
            @Override
            public Optional<CompilationResult> recompile(String tid, DesiredStateGraph c, ActualState a,
                    ActiveSituation s, DesiredStateGraphFactory f) {
                composedReplanCalls.add(tid + ":" + s.situationId());
                return Optional.of(CompilationResult.single(c));
            }
            @Override
            public Optional<CompilationResult> situationResolved(String tid, String sitId,
                    DesiredStateGraph c, ActualState a, DesiredStateGraphFactory f) {
                composedResolvedCalls.add(tid + ":" + sitId);
                return Optional.of(CompilationResult.single(c));
            }
        };

        SituationRecompiler directRecompiler = new SituationRecompiler() {
            @Override
            public Optional<CompilationResult> recompile(String tid, DesiredStateGraph c, ActualState a,
                    ActiveSituation s, DesiredStateGraphFactory f) {
                directRecompileCalls.add(tid + ":" + s.situationId());
                return Optional.of(CompilationResult.single(c));
            }
            @Override
            public Optional<CompilationResult> situationResolved(String tid, String sitId,
                    DesiredStateGraph c, ActualState a, DesiredStateGraphFactory f) {
                directResolvedCalls.add(tid + ":" + sitId);
                return Optional.of(CompilationResult.single(c));
            }
        };

        SituationRecompilerEngine engine = new SituationRecompilerEngine(List.of(directRecompiler));

        compositionEngine = new CrossDomainCompositionEngine(graphFactory);
        compositionEngine.registerDomain(new DomainRegistration(
                DOMAIN_A, CompilationResult.single(graphA),
                Set.of(TYPE_A), Set.of(), CompletionCondition.allPresent(),
                List.of(domainRecompiler), null));
        compositionEngine.registerDomain(new DomainRegistration(
                DOMAIN_B, CompilationResult.single(graphB),
                Set.of(TYPE_B), Set.of(), CompletionCondition.allPresent(),
                List.of(), null));
        compositionEngine.compose();

        var actualRouter = new DefaultActualStateAdapterRouter(List.of());

        TransitionPlanner planner = new TransitionPlanner();
        SimpleTransitionExecutor executor = new SimpleTransitionExecutor(
                new NodeStepExecutor(new DefaultNodeProvisionerRouter(List.of()), new NoOpHumanNodeHandler(),
                        new NoOpPendingApprovalHandler(), null));
        MergedEventSource eventSource = () -> Multi.createFrom().empty();
        FaultPolicyEngine faultPolicyEngine = new FaultPolicyEngine(List.of());

        loop = new ReconciliationLoop(planner, executor, actualRouter, faultPolicyEngine, eventSource);
        lifecycleManager = new LifecycleManager(loop);

        SituationSource situationSource = tenancyId -> activeSituations;

        dispatch = new SituationRecompilerDispatchCore(engine, lifecycleManager,
                loop, actualRouter, graphFactory, situationSource, compositionEngine);
    }

    @Test
    void triggeredDelegatesToCompositionEngineWhenActive() {
        DesiredStateGraph composed = graphA.overlay(graphB);
        loop.start("t1", composed);
        compositionEngine.setTenantState("t1", compositionEngine.initTenantState());

        SituationChangeEvent event = triggeredEvent("t1", "sit-1");
        dispatch.handleSituationChange(event);

        assertThat(composedReplanCalls).containsExactly("t1:sit-1");
        assertThat(directRecompileCalls).isEmpty();
    }

    @Test
    void triggeredInComposedModeAppliesRecomposedGraphNotDomainFragment() {
        DesiredStateGraph composed = graphA.overlay(graphB);
        loop.start("t1", composed);
        compositionEngine.setTenantState("t1", compositionEngine.initTenantState());

        SituationChangeEvent event = triggeredEvent("t1", "sit-1");
        dispatch.handleSituationChange(event);

        DesiredStateGraph desired = loop.getDesired("t1");
        assertThat(desired.nodes()).containsKey(NodeId.of("a1"));
        assertThat(desired.nodes()).containsKey(NodeId.of("b1"));
    }

    @Test
    void triggeredUsesDirectPathWhenCompositionNotActive() {
        var dispatchWithoutComposition = new SituationRecompilerDispatchCore(
                new SituationRecompilerEngine(List.of(new SituationRecompiler() {
                    @Override
                    public Optional<CompilationResult> recompile(String tid, DesiredStateGraph c, ActualState a,
                            ActiveSituation s, DesiredStateGraphFactory f) {
                        directRecompileCalls.add(tid + ":" + s.situationId());
                        return Optional.of(CompilationResult.single(c));
                    }
                })),
                lifecycleManager, loop,
                new DefaultActualStateAdapterRouter(List.of()),
                new DefaultDesiredStateGraphFactory(),
                tenancyId -> activeSituations,
                null);

        loop.start("t1", graphA);

        SituationChangeEvent event = triggeredEvent("t1", "sit-1");
        dispatchWithoutComposition.handleSituationChange(event);

        assertThat(directRecompileCalls).containsExactly("t1:sit-1");
        assertThat(composedReplanCalls).isEmpty();
    }

    @Test
    void coldStartDelegatesToCompositionEngineWhenActive() {
        DesiredStateGraph composed = graphA.overlay(graphB);
        loop.start("t1", composed);
        compositionEngine.setTenantState("t1", compositionEngine.initTenantState());

        activeSituations.add(new ActiveSituation("sit-cold", "key-1", "t1", 0.9,
                Map.of(), Instant.now().minusSeconds(60), Instant.now(), 3));

        dispatch.handleColdStart();

        assertThat(composedReplanCalls).containsExactly("t1:sit-cold");
        assertThat(directRecompileCalls).isEmpty();
    }


    @Test
    void drainRecompileDelegatesToCompositionEngineWhenActive() {
        DesiredStateGraph composed = graphA.overlay(graphB);
        loop.start("t1", composed);
        compositionEngine.setTenantState("t1", compositionEngine.initTenantState());

        ActiveSituation situation = new ActiveSituation("sit-drain", "key-1", "t1", 0.9,
                                                        Map.of(), Instant.now().minusSeconds(60), Instant.now(), 3);
        List<SituationRecompilerEngine.QueuedSituation> queued = List.of(
                new SituationRecompilerEngine.QueuedSituation.Recompile("t1", situation,
                                                                        new DefaultDesiredStateGraphFactory()));

        dispatch.handleDrain("t1", queued);

        assertThat(composedReplanCalls).containsExactly("t1:sit-drain");
        assertThat(directRecompileCalls).isEmpty();
    }


    @Test
    void drainRecompileUsesDirectPathWhenNotComposed() {
        loop.start("t1", graphA);

        var dispatchWithoutComposition = new SituationRecompilerDispatchCore(
                new SituationRecompilerEngine(List.of(new SituationRecompiler() {
                    @Override
                    public Optional<CompilationResult> recompile(String tid, DesiredStateGraph c, ActualState a,
                                                                 ActiveSituation s, DesiredStateGraphFactory f) {
                        directRecompileCalls.add(tid + ":" + s.situationId());
                        return Optional.of(CompilationResult.single(c));
                    }
                })),
                lifecycleManager, loop,
                new DefaultActualStateAdapterRouter(List.of()),
                new DefaultDesiredStateGraphFactory(),
                tenancyId -> activeSituations,
                null);

        ActiveSituation situation = new ActiveSituation("sit-drain", "key-1", "t1", 0.9,
                                                        Map.of(), Instant.now().minusSeconds(60), Instant.now(), 3);
        List<SituationRecompilerEngine.QueuedSituation> queued = List.of(
                new SituationRecompilerEngine.QueuedSituation.Recompile("t1", situation,
                                                                        new DefaultDesiredStateGraphFactory()));

        dispatchWithoutComposition.handleDrain("t1", queued);

        assertThat(directRecompileCalls).containsExactly("t1:sit-drain");
        assertThat(composedReplanCalls).isEmpty();
    }

    @Test
    void resolvedDelegatesToCompositionEngineWhenActive() {
        DesiredStateGraph composed = graphA.overlay(graphB);
        loop.start("t1", composed);
        compositionEngine.setTenantState("t1", compositionEngine.initTenantState());

        SituationChangeEvent event = resolvedEvent("t1", "sit-1");
        dispatch.handleSituationChange(event);

        assertThat(composedResolvedCalls).containsExactly("t1:sit-1");
        assertThat(directResolvedCalls).isEmpty();
    }

    @Test
    void resolvedUsesDirectPathWhenNotComposed() {
        loop.start("t1", graphA);

        SituationChangeEvent event = resolvedEvent("t1", "sit-1");
        var dispatchWithoutComposition = new SituationRecompilerDispatchCore(
                new SituationRecompilerEngine(List.of(new SituationRecompiler() {
                    @Override
                    public Optional<CompilationResult> recompile(String tid, DesiredStateGraph c, ActualState a,
                                                                 ActiveSituation s, DesiredStateGraphFactory f) {
                        return Optional.empty();
                    }

                    @Override
                    public Optional<CompilationResult> situationResolved(String tid, String sitId,
                                                                         DesiredStateGraph c, ActualState a, DesiredStateGraphFactory f) {
                        directResolvedCalls.add(tid + ":" + sitId);
                        return Optional.of(CompilationResult.single(c));
                    }
                })),
                lifecycleManager, loop,
                new DefaultActualStateAdapterRouter(List.of()),
                new DefaultDesiredStateGraphFactory(),
                tenancyId -> activeSituations,
                null);

        dispatchWithoutComposition.handleSituationChange(event);

        assertThat(directResolvedCalls).containsExactly("t1:sit-1");
        assertThat(composedResolvedCalls).isEmpty();
    }

    @Test
    void resolvedInComposedModeAppliesRecomposedGraph() {
        DesiredStateGraph composed = graphA.overlay(graphB);
        loop.start("t1", composed);
        compositionEngine.setTenantState("t1", compositionEngine.initTenantState());

        SituationChangeEvent event = resolvedEvent("t1", "sit-1");
        dispatch.handleSituationChange(event);

        DesiredStateGraph desired = loop.getDesired("t1");
        assertThat(desired.nodes()).containsKey(NodeId.of("a1"));
        assertThat(desired.nodes()).containsKey(NodeId.of("b1"));
    }

    @Test
    void drainResolvedDelegatesToCompositionEngineWhenActive() {
        DesiredStateGraph composed = graphA.overlay(graphB);
        loop.start("t1", composed);
        compositionEngine.setTenantState("t1", compositionEngine.initTenantState());

        List<SituationRecompilerEngine.QueuedSituation> queued = List.of(
                new SituationRecompilerEngine.QueuedSituation.Resolved("t1", "sit-drain",
                                                                       new DefaultDesiredStateGraphFactory()));

        dispatch.handleDrain("t1", queued);

        assertThat(composedResolvedCalls).containsExactly("t1:sit-drain");
        assertThat(directResolvedCalls).isEmpty();
    }

    @Test
    void drainResolvedUsesDirectPathWhenNotComposed() {
        loop.start("t1", graphA);

        var dispatchWithoutComposition = new SituationRecompilerDispatchCore(
                new SituationRecompilerEngine(List.of(new SituationRecompiler() {
                    @Override
                    public Optional<CompilationResult> recompile(String tid, DesiredStateGraph c, ActualState a,
                                                                 ActiveSituation s, DesiredStateGraphFactory f) {
                        return Optional.empty();
                    }

                    @Override
                    public Optional<CompilationResult> situationResolved(String tid, String sitId,
                                                                         DesiredStateGraph c, ActualState a, DesiredStateGraphFactory f) {
                        directResolvedCalls.add(tid + ":" + sitId);
                        return Optional.of(CompilationResult.single(c));
                    }
                })),
                lifecycleManager, loop,
                new DefaultActualStateAdapterRouter(List.of()),
                new DefaultDesiredStateGraphFactory(),
                tenancyId -> activeSituations,
                null);

        List<SituationRecompilerEngine.QueuedSituation> queued = List.of(
                new SituationRecompilerEngine.QueuedSituation.Resolved("t1", "sit-drain",
                                                                       new DefaultDesiredStateGraphFactory()));

        dispatchWithoutComposition.handleDrain("t1", queued);

        assertThat(directResolvedCalls).containsExactly("t1:sit-drain");
        assertThat(composedResolvedCalls).isEmpty();
    }


    private SituationChangeEvent triggeredEvent(String tenancyId, String situationId) {
        var ctx = SituationContext.initial(situationId, "key-1", tenancyId, Instant.now())
                .withDetection(new DetectionResult("g1", 0.9, DetectionSignal.DETECTED, Map.of()), Instant.now());
        return new SituationChangeEvent(tenancyId, situationId, "key-1",
                SituationChangeEvent.ChangeType.TRIGGERED, ctx, Map.of());
    }

    private SituationChangeEvent resolvedEvent(String tenancyId, String situationId) {
        var ctx = SituationContext.initial(situationId, "key-1", tenancyId, Instant.now())
                                  .withDetection(new DetectionResult("g1", 0.9, DetectionSignal.DETECTED, Map.of()), Instant.now());
        return new SituationChangeEvent(tenancyId, situationId, "key-1",
                                        SituationChangeEvent.ChangeType.RESOLVED, ctx, Map.of());
    }

}
