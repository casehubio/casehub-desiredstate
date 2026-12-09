package io.casehub.desiredstate.runtime.composition;

import io.casehub.desiredstate.api.ActualState;
import io.casehub.desiredstate.api.CompilationResult;
import io.casehub.desiredstate.api.CompletionCondition;
import io.casehub.desiredstate.api.Dependency;
import io.casehub.desiredstate.api.DesiredNode;
import io.casehub.desiredstate.api.DesiredStateGraph;
import io.casehub.desiredstate.api.DesiredStateGraphFactory;
import io.casehub.desiredstate.api.DomainId;
import io.casehub.desiredstate.api.GlobalReconciliationListener;
import io.casehub.desiredstate.api.NodeId;
import io.casehub.desiredstate.api.NodeType;
import io.casehub.desiredstate.api.Phase;
import io.casehub.desiredstate.api.SituationRecompiler;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Logger;

public class CrossDomainCompositionEngine implements GlobalReconciliationListener {

    private static final Logger LOG = Logger.getLogger(CrossDomainCompositionEngine.class.getName());

    private final DesiredStateGraphFactory graphFactory;
    private volatile boolean composed = false;

    private final Map<DomainId, DomainRegistration> domainConfigs = new LinkedHashMap<>();
    private final Map<SituationRecompiler, DomainId> recompilerIndex = new IdentityHashMap<>();
    private List<Map.Entry<SituationRecompiler, DomainId>> sortedRecompilers = List.of();
    private List<SituationRecompiler> sortedCrossDomainRecompilers = List.of();
    private List<DomainId> topologicalOrder = List.of();

    private final ConcurrentHashMap<String, TenantCompositionState> tenantStates = new ConcurrentHashMap<>();
    private final Object recomposeLock = new Object();
    private final io.casehub.desiredstate.runtime.ReconciliationEventEmitter eventEmitter;
    private final java.util.function.Consumer<io.cloudevents.CloudEvent> cloudEventSink;


    public CrossDomainCompositionEngine(DesiredStateGraphFactory graphFactory) {
        this(graphFactory, null, null);
    }

    public CrossDomainCompositionEngine(DesiredStateGraphFactory graphFactory, io.casehub.desiredstate.runtime.ReconciliationEventEmitter eventEmitter, java.util.function.Consumer<io.cloudevents.CloudEvent> cloudEventSink) {
        this.graphFactory   = graphFactory;
        this.eventEmitter   = eventEmitter;
        this.cloudEventSink = cloudEventSink;
    }


    public void registerDomain(DomainRegistration registration) {
        if (composed) {
            throw new IllegalStateException(
                "Cannot register domain '" + registration.domainId()
                + "' — composition already completed. "
                + "Ensure domain registrar @Priority is below PLATFORM_AFTER + 1000.");
        }
        domainConfigs.put(registration.domainId(), registration);
        for (SituationRecompiler r : registration.situationRecompilers()) {
            recompilerIndex.put(r, registration.domainId());
        }
    }

    public int registrationCount() { return domainConfigs.size(); }
    public boolean isActive() { return composed && registrationCount() > 1; }
    public List<DomainId> topologicalOrder() { return topologicalOrder; }
    DesiredStateGraphFactory graphFactory() { return graphFactory; }
    void markComposed() { this.composed = true; }

    static Set<NodeType> effectiveProvides(DesiredStateGraph graph) {
        return graph.nodes().values().stream()
                    .map(DesiredNode::type)
                    .collect(java.util.stream.Collectors.toSet());
    }

    ProvidesChange detectProvidesChange(
            DomainId domainId, Set<NodeType> newEffective,
            TenantCompositionState state) {
        Set<NodeType> previous = state.effectiveProvides().get(domainId);
        if (previous == null) {previous = Set.of();}
        var added = new LinkedHashSet<>(newEffective);
        added.removeAll(previous);
        var removed = new LinkedHashSet<>(previous);
        removed.removeAll(newEffective);
        return new ProvidesChange(domainId, added, removed);
    }

    TenantCompositionState cascadeRecompilation(DomainId triggerDomain, ProvidesChange initialChange, TenantCompositionState tenantState, String tenancyId, ActualState actual, DesiredStateGraphFactory factory) {
        Set<DomainId> visited = new LinkedHashSet<>();
        visited.add(triggerDomain);

        Map<DomainId, Map<DomainId, ProvidesChange>> pending = new LinkedHashMap<>();
        addAffectedDownstream(triggerDomain, initialChange, pending);

        if (eventEmitter != null) {
            emitEvent(eventEmitter.cascadeTriggered(new CascadeTriggeredData(
                    tenancyId, triggerDomain.value(),
                    initialChange.added().stream().map(NodeType::value).collect(java.util.stream.Collectors.toSet()),
                    initialChange.removed().stream().map(NodeType::value).collect(java.util.stream.Collectors.toSet()),
                    pending.size())));
        }

        TenantCompositionState currentState      = tenantState;
        List<String>           recompiledDomains = new ArrayList<>();

        for (DomainId domainId : topologicalOrder) {
            if (!pending.containsKey(domainId)) {continue;}
            if (visited.contains(domainId)) {continue;}
            visited.add(domainId);

            Map<DomainId, ProvidesChange> upstreamChanges = pending.get(domainId);
            DomainRegistration            reg             = domainConfigs.get(domainId);

            Set<NodeType> addedTypes   = new LinkedHashSet<>();
            Set<NodeType> removedTypes = new LinkedHashSet<>();
            for (ProvidesChange change : upstreamChanges.values()) {
                for (NodeType t : change.added()) {
                    if (reg.requires().contains(t)) {addedTypes.add(t);}
                }
                for (NodeType t : change.removed()) {
                    if (reg.requires().contains(t)) {removedTypes.add(t);}
                }
            }
            if (addedTypes.isEmpty() && removedTypes.isEmpty()) {continue;}

            if (reg.cascadeRecompiler() == null) {
                Set<NodeType> allProvided = new LinkedHashSet<>();
                for (var ep : currentState.effectiveProvides().values()) {
                    allProvided.addAll(ep);
                }
                for (NodeType required : removedTypes) {
                    if (!allProvided.contains(required)) {
                        if (eventEmitter != null) {
                            emitEvent(eventEmitter.cascadeCompleted(new CascadeCompletedData(
                                    tenancyId, triggerDomain.value(), recompiledDomains, true,
                                    "Domain '" + domainId.value() + "' requires '" + required.value() + "' but no domain provides it")));
                        }
                        throw new IllegalStateException("Domain '" + domainId.value() + "' requires NodeType '" + required.value() + "' but it was removed during cascade and no domain provides it. Domain '" + domainId.value() + "' has no CascadeRecompiler to adapt. Register a CascadeRecompiler or ensure upstream domains preserve required types.");
                    }
                }
                continue;
            }

            CascadeContext              context = new CascadeContext(addedTypes, removedTypes, upstreamChanges, currentState.phases().get(domainId).currentGraph(), actual, tenancyId);
            Optional<CompilationResult> result  = reg.cascadeRecompiler().recompile(context, factory);

            boolean providesChanged = false;
            if (result.isPresent()) {
                currentState = currentState.withPhase(domainId, currentState.phases().get(domainId).withResult(result.get()));
                Set<NodeType>  newEffective = effectiveProvides(currentState.phases().get(domainId).currentGraph());
                ProvidesChange newChange    = detectProvidesChange(domainId, newEffective, currentState);
                currentState = currentState.withEffectiveProvides(domainId, newEffective);
                for (NodeType t : newEffective) {
                    for (var otherEntry : currentState.effectiveProvides().entrySet()) {
                        if (!otherEntry.getKey().equals(domainId) && otherEntry.getValue().contains(t)) {
                            throw new IllegalStateException("CascadeRecompiler for domain '" + domainId.value() + "' introduced NodeType '" + t.value() + "' which is already provided by domain '" + otherEntry.getKey().value() + "'. CascadeRecompilers must not create duplicate providers.");
                        }
                    }
                }
                providesChanged = !newChange.isEmpty();
                if (providesChanged) {
                    addAffectedDownstream(domainId, newChange, pending);
                }
                recompiledDomains.add(domainId.value());
            }

            if (eventEmitter != null) {
                emitEvent(eventEmitter.cascadeDomainRecompiled(new CascadeDomainRecompiledData(
                        tenancyId, triggerDomain.value(), domainId.value(),
                        addedTypes.stream().map(NodeType::value).collect(java.util.stream.Collectors.toSet()),
                        removedTypes.stream().map(NodeType::value).collect(java.util.stream.Collectors.toSet()),
                        result.isPresent(), providesChanged)));
            }
        }

        if (eventEmitter != null) {
            emitEvent(eventEmitter.cascadeCompleted(new CascadeCompletedData(
                    tenancyId, triggerDomain.value(), recompiledDomains, false, null)));
        }

        return currentState;
    }

    private void addAffectedDownstream(DomainId source, ProvidesChange change, Map<DomainId, Map<DomainId, ProvidesChange>> pending) {
        Set<NodeType> changedTypes = new LinkedHashSet<>(change.added());
        changedTypes.addAll(change.removed());
        for (var entry : domainConfigs.entrySet()) {
            DomainId downId = entry.getKey();
            if (downId.equals(source)) {continue;}
            DomainRegistration reg      = entry.getValue();
            boolean            affected = false;
            for (NodeType req : reg.requires()) {
                if (changedTypes.contains(req)) {
                    affected = true;
                    break;
                }
            }
            if (affected) {
                pending.computeIfAbsent(downId, k -> new LinkedHashMap<>()).put(source, change);
            }
        }
    }

    private void emitEvent(io.cloudevents.CloudEvent event) {
        if (cloudEventSink != null) {
            cloudEventSink.accept(event);
        }
    }


    public void compose() {
        validate();
        composed = true;
    }

    public TenantCompositionState initTenantState() {
        Map<DomainId, DomainPhaseState> phases    = new LinkedHashMap<>();
        Map<DomainId, Set<NodeType>>    effective = new LinkedHashMap<>();
        for (DomainId id : topologicalOrder) {
            var reg        = domainConfigs.get(id);
            var phaseState = new DomainPhaseState(reg.compilationResult(), 0);
            phases.put(id, phaseState);
            effective.put(id, effectiveProvides(phaseState.currentGraph()));
        }
        return new TenantCompositionState(Map.copyOf(phases), Map.copyOf(effective));
    }


    public void validate() {
        validateDuplicateProvides();
        validateUnsatisfiedRequires();
        topologicalOrder = computeTopologicalOrder();
        validateNodeIdUniqueness();
        buildSortedRecompilers();
    }

    private void validateDuplicateProvides() {
        Map<NodeType, DomainId> seen = new LinkedHashMap<>();
        for (var entry : domainConfigs.entrySet()) {
            for (NodeType type : entry.getValue().provides()) {
                DomainId prev = seen.put(type, entry.getKey());
                if (prev != null) {
                    throw new IllegalStateException(
                        "NodeType '" + type.value() + "' provided by both '"
                        + prev.value() + "' and '" + entry.getKey().value()
                        + "' — each NodeType must be provided by exactly one domain.");
                }
            }
        }
    }

    private void validateUnsatisfiedRequires() {
        Set<NodeType> allProvided = new LinkedHashSet<>();
        for (var reg : domainConfigs.values()) allProvided.addAll(reg.provides());
        for (var entry : domainConfigs.entrySet()) {
            for (NodeType req : entry.getValue().requires()) {
                if (!allProvided.contains(req)) {
                    throw new IllegalStateException(
                        "Domain '" + entry.getKey().value() + "' requires NodeType '"
                        + req.value() + "' but no domain provides it.");
                }
            }
        }
    }

    List<DomainId> computeTopologicalOrder() {
        Map<NodeType, DomainId> providerOf = new LinkedHashMap<>();
        for (var entry : domainConfigs.entrySet())
            for (NodeType t : entry.getValue().provides())
                providerOf.put(t, entry.getKey());

        Map<DomainId, Set<DomainId>> dependsOn = new LinkedHashMap<>();
        Map<DomainId, Integer> inDegree = new LinkedHashMap<>();
        for (DomainId id : domainConfigs.keySet()) {
            dependsOn.put(id, new LinkedHashSet<>());
            inDegree.put(id, 0);
        }
        for (var entry : domainConfigs.entrySet()) {
            for (NodeType req : entry.getValue().requires()) {
                DomainId provider = providerOf.get(req);
                if (provider != null && !provider.equals(entry.getKey())
                        && dependsOn.get(entry.getKey()).add(provider)) {
                    inDegree.merge(entry.getKey(), 1, Integer::sum);
                }
            }
        }

        Deque<DomainId> queue = new ArrayDeque<>();
        for (var entry : inDegree.entrySet())
            if (entry.getValue() == 0) queue.add(entry.getKey());
        List<DomainId> sorted = new ArrayList<>();
        while (!queue.isEmpty()) {
            DomainId current = queue.poll();
            sorted.add(current);
            for (var entry : dependsOn.entrySet()) {
                if (entry.getValue().contains(current)) {
                    int newDeg = inDegree.merge(entry.getKey(), -1, Integer::sum);
                    if (newDeg == 0) queue.add(entry.getKey());
                }
            }
        }
        if (sorted.size() != domainConfigs.size()) {
            throw new IllegalStateException(
                "Circular dependency detected among domains: "
                + domainConfigs.keySet().stream()
                    .filter(id -> !sorted.contains(id))
                    .map(DomainId::value)
                    .toList());
        }
        return List.copyOf(sorted);
    }

    private void validateNodeIdUniqueness() {
        Map<NodeId, DomainId> seen = new LinkedHashMap<>();
        Map<NodeId, DesiredNode> nodeIndex = new LinkedHashMap<>();
        for (DomainId domainId : topologicalOrder) {
            var reg = domainConfigs.get(domainId);
            DesiredStateGraph graph = new DomainPhaseState(reg.compilationResult(), 0).currentGraph();
            for (var entry : graph.nodes().entrySet()) {
                DomainId prev = seen.get(entry.getKey());
                if (prev != null) {
                    DesiredNode prevNode = nodeIndex.get(entry.getKey());
                    if (!prevNode.equals(entry.getValue())) {
                        throw new IllegalStateException(
                            "Node ID '" + entry.getKey().value() + "' exists in both domain '"
                            + prev.value() + "' and '" + domainId.value()
                            + "' with different specs.");
                    }
                } else {
                    seen.put(entry.getKey(), domainId);
                    nodeIndex.put(entry.getKey(), entry.getValue());
                }
            }
        }
    }

    private void buildSortedRecompilers() {
        sortedRecompilers = recompilerIndex.entrySet().stream()
            .sorted(Comparator.comparingInt(e -> e.getKey().priority()))
            .map(e -> Map.entry(e.getKey(), e.getValue()))
            .toList();
    }

    Map<DomainId, DomainRegistration> domainConfigs() { return domainConfigs; }
    ConcurrentHashMap<String, TenantCompositionState> tenantStates() { return tenantStates; }

    public DesiredStateGraph recompose(String tenancyId, TenantCompositionState tenantState) {
        DesiredStateGraph composed = graphFactory.empty();
        for (DomainId domainId : topologicalOrder) {
            DomainPhaseState phaseState = tenantState.phases().get(domainId);
            composed = composed.overlay(phaseState.currentGraph());
        }
        composed = addCrossDomainEdges(composed, tenantState);
        return composed;
    }

    public DesiredStateGraph buildMetaGraph() {
        Map<NodeType, DomainId> providerOf = new LinkedHashMap<>();
        for (var entry : domainConfigs.entrySet()) {
            for (NodeType t : entry.getValue().provides()) {providerOf.put(t, entry.getKey());}
        }

        List<DesiredNode> nodes = new ArrayList<>();
        List<Dependency>  deps  = new ArrayList<>();
        for (DomainId id : topologicalOrder) {
            var reg    = domainConfigs.get(id);
            var spec   = new DomainNodeSpec(id, reg);
            var nodeId = NodeId.of("domain:" + id.value());
            nodes.add(new DesiredNode(nodeId, spec, io.casehub.desiredstate.api.HumanGating.NONE));

            for (NodeType req : reg.requires()) {
                DomainId provider = providerOf.get(req);
                if (provider != null) {
                    deps.add(new Dependency(nodeId, NodeId.of("domain:" + provider.value())));
                }
            }
        }
        return graphFactory.of(nodes, deps);
    }


    private DesiredStateGraph addCrossDomainEdges(DesiredStateGraph composed, TenantCompositionState tenantState) {
        Map<NodeType, DomainId> providerOf = new LinkedHashMap<>();
        for (DomainId id : topologicalOrder) {
            Set<NodeType> provides = tenantState.effectiveProvides().get(id);
            if (provides == null) provides = domainConfigs.get(id).provides();
            for (NodeType t : provides)
                providerOf.put(t, id);
        }

        for (DomainId domainId : topologicalOrder) {
            var reg = domainConfigs.get(domainId);
            if (reg.requires().isEmpty()) continue;

            Set<NodeId> dependentRoots = tenantState.phases().get(domainId).currentGraph().roots();
            for (NodeType reqType : reg.requires()) {
                DomainId providerId = providerOf.get(reqType);
                if (providerId == null) continue;
                DesiredStateGraph providerGraph = tenantState.phases().get(providerId).currentGraph();
                for (var nodeEntry : providerGraph.nodes().entrySet()) {
                    if (nodeEntry.getValue().type().equals(reqType)) {
                        for (NodeId root : dependentRoots) {
                            composed = composed.withDependency(
                                new Dependency(root, nodeEntry.getKey()));
                        }
                    }
                }
            }
        }
        return composed;
    }


    public void setTenantState(String tenancyId, TenantCompositionState state) {
        tenantStates.put(tenancyId, state);
    }

    public TenantCompositionState getTenantState(String tenancyId) {
        return tenantStates.get(tenancyId);
    }


    public Optional<CompilationResult> handleReplan(String tenancyId, ActualState actual, io.casehub.ras.api.ActiveSituation situation, DesiredStateGraphFactory factory) {
        TenantCompositionState tenantState = tenantStates.get(tenancyId);
        if (tenantState == null) {return Optional.empty();}

        synchronized (recomposeLock) {
            TenantCompositionState current = tenantStates.get(tenancyId);
            if (current == null) {return Optional.empty();}

            for (var entry : sortedRecompilers) {
                SituationRecompiler recompiler  = entry.getKey();
                DomainId            domainId    = entry.getValue();
                DomainPhaseState    phaseState  = current.phases().get(domainId);
                DesiredStateGraph   domainGraph = phaseState.currentGraph();

                Optional<CompilationResult> result = recompiler.recompile(tenancyId, domainGraph, actual, situation, factory);
                if (result.isPresent()) {
                    current = current.withPhase(domainId, current.phases().get(domainId).withResult(result.get()));

                    Set<NodeType> newEffective = effectiveProvides(current.phases().get(domainId).currentGraph());
                    current = current.withEffectiveProvides(domainId, newEffective);

                    ProvidesChange change = detectProvidesChange(domainId, newEffective, tenantState);

                    if (!change.isEmpty()) {
                        current = cascadeRecompilation(domainId, change, current, tenancyId, actual, factory);
                    }

                    tenantStates.put(tenancyId, current);
                    return result;
                }
            }
        }
        return Optional.empty();
    }

    public Optional<CompilationResult> handleResolved(String tenancyId, String situationId, ActualState actual, DesiredStateGraphFactory factory) {
        TenantCompositionState tenantState = tenantStates.get(tenancyId);
        if (tenantState == null) {return Optional.empty();}

        synchronized (recomposeLock) {
            TenantCompositionState current = tenantStates.get(tenancyId);
            if (current == null) {return Optional.empty();}

            for (var entry : sortedRecompilers) {
                SituationRecompiler recompiler  = entry.getKey();
                DomainId            domainId    = entry.getValue();
                DomainPhaseState    phaseState  = current.phases().get(domainId);
                DesiredStateGraph   domainGraph = phaseState.currentGraph();

                Optional<CompilationResult> result = recompiler.situationResolved(tenancyId, situationId, domainGraph, actual, factory);
                if (result.isPresent()) {
                    current = current.withPhase(domainId, current.phases().get(domainId).withResult(result.get()));

                    Set<NodeType> newEffective = effectiveProvides(current.phases().get(domainId).currentGraph());
                    current = current.withEffectiveProvides(domainId, newEffective);

                    ProvidesChange change = detectProvidesChange(domainId, newEffective, tenantState);

                    if (!change.isEmpty()) {
                        current = cascadeRecompilation(domainId, change, current, tenancyId, actual, factory);
                    }

                    tenantStates.put(tenancyId, current);
                    return result;
                }
            }
        }
        return Optional.empty();
    }


    @Override
    public void onReconciliationCycleCompleted(String tenancyId, DesiredStateGraph desired, ActualState actual) {
        TenantCompositionState tenantState = tenantStates.get(tenancyId);
        if (tenantState == null) {return;}

        synchronized (recomposeLock) {
            boolean                recomposeNeeded = false;
            TenantCompositionState current         = tenantStates.get(tenancyId);
            if (current == null) {return;}

            for (DomainId domainId : topologicalOrder) {
                DomainPhaseState phaseState = current.phases().get(domainId);
                if (!phaseState.hasLifecycle() || phaseState.isAtFinalPhase()) {continue;}

                CompilationResult.Lifecycle lc           = (CompilationResult.Lifecycle) phaseState.currentResult();
                Phase                       currentPhase = lc.phases().get(phaseState.phaseIndex());
                CompletionCondition         condition    = currentPhase.completionCondition();

                DesiredStateGraph domainGraph = phaseState.currentGraph();
                if (condition.isComplete(domainGraph, actual)) {
                    current         = current.withPhase(domainId, phaseState.withAdvancedPhase());
                    recomposeNeeded = true;
                    LOG.info("Domain '" + domainId.value() + "' phase transition: '"
                             + currentPhase.id() + "' → '"
                             + lc.phases().get(phaseState.phaseIndex() + 1).id() + "'");

                    Set<NodeType> newEffective = effectiveProvides(
                            current.phases().get(domainId).currentGraph());
                    ProvidesChange change = detectProvidesChange(
                            domainId, newEffective, current);
                    current = current.withEffectiveProvides(domainId, newEffective);

                    if (!change.isEmpty()) {
                        current = cascadeRecompilation(
                                domainId, change, current, tenancyId, actual, graphFactory);
                    }
                }
            }

            if (recomposeNeeded) {
                tenantStates.put(tenancyId, current);
            }
        }
    }

    @Override
    public void onTenantStopped(String tenancyId) {
        tenantStates.remove(tenancyId);
    }
}
