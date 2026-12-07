# Cascade Recompilation When a Domain's Provides Set Changes

**Issue:** casehubio/casehub-desiredstate#141
**Branch:** `issue-141-cascade-recompilation`
**Parent spec:** `issue-140-cross-domain-orchestration/2026-09-13-cross-domain-orchestration-design.md` §5.6.2

## 1. Problem

When `CrossDomainCompositionEngine.handleReplan()` applies a domain's recompiled
`CompilationResult`, the engine updates the domain's `DomainPhaseState` but does
not check whether the new result changes the domain's effective provides set —
the set of `NodeType`s present in the domain's graph nodes.

If a domain's recompilation adds or removes `NodeType`s, downstream domains whose
`requires` reference the changed types may hold stale graphs. Currently this is
silent — no error, no cascade, no event.

The original spec (§5.6.2) deferred this: "fail fast with descriptive error.
Cascade recompilation is tracked in #141."

## 2. Solution Overview

Detect provides-set changes after every domain recompilation inside `handleReplan()`.
When changes are detected, cascade recompilation to affected downstream domains
in topological order. Domains opt into cascade handling via a new `CascadeRecompiler`
SPI on `DomainRegistration`. Domains without a `CascadeRecompiler` whose `requires`
are broken by an upstream change trigger a fail-fast error.

**Scope:** This spec covers cascade recompilation in **flattened mode** only
(the default composition mode). Hierarchical mode cascade requires a
fundamentally different trigger mechanism — inner loops run independently
and the meta-loop would need to observe inner loop provides changes.
Hierarchical mode cascade is tracked in #299.

**Prerequisites:** This design assumes all situation-triggered recompilations
route through `CrossDomainCompositionEngine.handleReplan()` when composition
is active, as specified in parent spec §5.6.1. Currently,
`SituationRecompilerDispatchCore` calls `SituationRecompilerEngine.recompile()`
directly and applies the result via `LifecycleManager.updateDesired()` —
bypassing the composition engine entirely. This must be updated before
cascade is functional via the CDI event path (#300).

## 3. Provides-Set Change Detection

### 3.1 Detection mechanism

After a `SituationRecompiler` returns a `CompilationResult`, extract all distinct
`NodeType`s from the new graph's nodes:

```java
Set<NodeType> effectiveProvides(DesiredStateGraph graph) {
    return graph.nodes().values().stream()
        .map(DesiredNode::type)
        .collect(Collectors.toSet());
}
```

Compare against the domain's current effective provides from
`tenantState.effectiveProvides().get(domainId)` (see §3.3 for tracking).
The difference yields two sets:

- **added**: types in the new graph not in the previous effective provides
- **removed**: types in the previous effective provides not in the new graph

A `ProvidesChange` record captures this:

```java
public record ProvidesChange(
    DomainId domainId,
    Set<NodeType> added,
    Set<NodeType> removed
) {
    public boolean isEmpty() { return added.isEmpty() && removed.isEmpty(); }
}
```

### 3.2 When detection runs

Detection runs inside `handleReplan()`, after a domain's `DomainPhaseState` is
updated with the new `CompilationResult`, but before the method returns. This
ensures the cascade happens within the existing `recomposeLock` synchronization.

### 3.3 Tracking effective provides

The declared `DomainRegistration.provides()` is the initial provides set. After
cascade recompilation, a domain's effective provides may differ from its
declaration. `TenantCompositionState` tracks the effective provides per domain
per tenant:

```java
record TenantCompositionState(
    Map<DomainId, DomainPhaseState> phases,
    Map<DomainId, Set<NodeType>> effectiveProvides
) { ... }
```

The `effectiveProvides` map is initialized from each domain's initial
graph at `initTenantState()` (see §8.2) and updated after each
recompilation (situation-triggered or cascade-triggered). Detection
compares against the tenant-level effective provides, not the static
registration.

## 4. CascadeRecompiler SPI

### 4.1 Interface

A new functional interface in `runtime-core` (composition package):

```java
@FunctionalInterface
public interface CascadeRecompiler {
    Optional<CompilationResult> recompile(
        CascadeContext context, DesiredStateGraphFactory factory);
}
```

### 4.2 CascadeContext

```java
public record CascadeContext(
    Set<NodeType> addedTypes,
    Set<NodeType> removedTypes,
    Map<DomainId, ProvidesChange> upstreamChanges,
    DesiredStateGraph currentDomainGraph,
    ActualState actual,
    String tenancyId
) {}
```

The downstream domain receives:
- **addedTypes / removedTypes**: the union of all upstream changes that
  affect this domain's `requires` set. These are the primary decision data
  — the CascadeRecompiler acts on the aggregate set of type changes, not
  individual upstream changes
- **upstreamChanges**: per-upstream detail for cases where the adaptation
  logic depends on which specific upstream changed (e.g., different
  handling for infra vs. monitoring changes). Also valuable for diagnostics
  and event data
- **currentDomainGraph**: this domain's current graph (not the composed graph)
- **actual**: the current `ActualState` snapshot, enabling state-aware
  adaptation decisions (e.g., distinguishing PRESENT nodes that need
  graceful deprovisioning from ABSENT nodes that can simply be removed)
- **tenancyId**: the tenant ID

The aggregated type sets handle diamond-shaped dependency graphs correctly:
when domain C depends on both A and B, and both change their provides sets,
C's CascadeRecompiler receives the union of all changes — no upstream
change is silently dropped.

### 4.3 Registration

`DomainRegistration` gains an optional `CascadeRecompiler`:

```java
public record DomainRegistration(
    DomainId domainId,
    CompilationResult compilationResult,
    Set<NodeType> provides,
    Set<NodeType> requires,
    CompletionCondition readinessCondition,
    List<SituationRecompiler> situationRecompilers,
    CascadeRecompiler cascadeRecompiler          // nullable — opt-in
) { ... }
```

The builder gains `.cascadeRecompiler(CascadeRecompiler)`. Default is `null`
(no cascade handling — fail-fast on broken requires).

The compact constructor stores `cascadeRecompiler` as null directly — no
conversion to a no-op sentinel. The cascade algorithm explicitly checks
`if domain has no CascadeRecompiler` (null check), which preserves the
fail-fast path as the default behavior. A no-op sentinel would suppress
fail-fast, defeating the safety-by-default design.

### 4.4 Contract

- Returns `Optional.empty()` if the domain can tolerate the upstream change
  without recompilation (e.g., the removed types were not actually used)
- Returns `Optional.of(result)` with a new `CompilationResult` adapted to the
  upstream change
- The recompiler MUST NOT modify the upstream domain's graph — it only controls
  its own domain's output
- The recompiler MUST NOT introduce node types that are already in another
  domain's effective provides — this would create a duplicate-provider conflict
  that violates the domain separation model. The cascade algorithm validates
  this post-recompile (§5.1) and throws `IllegalStateException` on violation
- If the recompiler throws, the cascade is aborted and the exception propagates
  to the caller

## 5. Cascade Execution

### 5.1 Algorithm

After detecting a provides-set change for domain D:

```
cascade(triggerDomain, initialChange, tenantState, actual) → TenantCompositionState:
    visited = {triggerDomain}
    // Map: downstream → (upstream → ProvidesChange)
    // Accumulates changes from all upstream domains that affect each downstream
    pending = {}
    for each downstream domain of triggerDomain
        whose requires ∩ (initialChange.added ∪ initialChange.removed) ≠ ∅:
        pending[downstream][triggerDomain] = initialChange

    // Thread immutable state through the loop — each mutation creates a new instance
    currentState = tenantState

    for domain in topologicalOrder:  // stable iteration over all domains
        if domain not in pending: continue
        if domain in visited: continue
        visited.add(domain)

        upstreamChanges = pending[domain]  // Map<DomainId, ProvidesChange>

        // Compute aggregated type sets from all upstream changes
        addedTypes = union of all upstreamChanges.values().added ∩ domain.requires
        removedTypes = union of all upstreamChanges.values().removed ∩ domain.requires
        if addedTypes is empty and removedTypes is empty: continue

        if domain has no CascadeRecompiler:
            // Check if any required type is now unsatisfied (§5.4)
            // Uses currentState (not original tenantState) — reflects earlier iterations
            allProvided = union of currentState.effectiveProvides for all domains
            for each type in removedTypes:
                if type not in allProvided:
                    throw IllegalStateException (fail-fast)
            continue

        context = CascadeContext(addedTypes, removedTypes, upstreamChanges,
                                 currentState.phases[domain].currentGraph, actual, tenancyId)
        result = domain.cascadeRecompiler.recompile(context, factory)

        if result is present:
            currentState = currentState.withPhase(domain, phaseState.withResult(result))
            newEffective = effectiveProvides(currentState.phases[domain].currentGraph)

            // Validate no duplicate providers (§4.4 contract)
            for each type in newEffective:
                for each other domain d where d ≠ domain:
                    if type in currentState.effectiveProvides[d]:
                        throw IllegalStateException(
                            "CascadeRecompiler for domain '" + domain + "' introduced "
                            + "NodeType '" + type + "' which is already provided by "
                            + "domain '" + d + "'. CascadeRecompilers must not create "
                            + "duplicate providers.")

            newChange = detectProvidesChange(domain, newEffective, currentState)
            currentState = currentState.withEffectiveProvides(domain, newEffective)
            if newChange is not empty:
                for each downstream domain of domain
                    whose requires ∩ (newChange.added ∪ newChange.removed) ≠ ∅:
                    pending[downstream][domain] = newChange

        // If result is empty: domain tolerates the change, no cascade

    return currentState
```

The `pending` map uses a nested structure (`Map<DomainId, Map<DomainId,
ProvidesChange>>`) to accumulate changes from multiple upstream domains.
This correctly handles diamond-shaped dependency graphs: when domain C
depends on both A and B, and both A and B change their provides sets, C's
pending entry accumulates both changes. The CascadeRecompiler receives the
aggregated type sets (union of all upstream additions/removals filtered to
the domain's requires) plus per-upstream detail.

The algorithm iterates in topological order over all registered domains,
processing only those in the `pending` map. This ensures each domain is
visited at most once, in the correct order relative to its upstream
dependencies. When a domain's recompilation produces its own provides-set
change, its downstream domains accumulate the new change in `pending` —
they will be reached later in the topological iteration.

### 5.2 Topological ordering

The cascade queue processes domains in topological order (the same
`topologicalOrder` computed at `compose()` time). This ensures upstream
domains are always processed before their dependents.

### 5.3 Safety bounds

- **Visited set**: prevents infinite loops from any theoretical cycle
  (should not occur given topological ordering, but defensive)
- **Max depth**: bounded by `domainConfigs.size()` — a cascade cannot
  visit more domains than exist
- **No-op termination**: if a domain's `CascadeRecompiler` returns
  `Optional.empty()` or the new result has no provides-set change,
  the cascade does not propagate further through that path

### 5.4 Fail-fast fallback

When a domain has no `CascadeRecompiler` and an upstream change removes
a `NodeType` that the domain requires, the engine checks whether the type
is still provided by any other domain:

```java
// Uses the current (threaded) state, not the original — reflects
// effectiveProvides updates from earlier cascade iterations
Set<NodeType> allProvided = currentState.effectiveProvides().values().stream()
    .flatMap(Set::stream)
    .collect(Collectors.toSet());

for (NodeType required : removedTypes) {
    if (!allProvided.contains(required)) {
        throw new IllegalStateException(
            "Domain '" + domainId.value() + "' requires NodeType '"
            + required.value() + "' but it was removed during cascade "
            + "and no domain provides it. Domain '" + domainId.value()
            + "' has no CascadeRecompiler to adapt. Register a "
            + "CascadeRecompiler or ensure upstream domains preserve "
            + "required types.");
    }
}
```

If the removed type is still provided by another domain (possible in
graphs with multiple providers across different type categories), the
domain without a CascadeRecompiler is not affected and no error is thrown.

This preserves the original §5.6.2 behavior as the default — cascade
handling is opt-in.

### 5.5 Lifecycle CompilationResult interaction

If a `CascadeRecompiler` returns `CompilationResult.Lifecycle` (multi-phase),
`DomainPhaseState.withResult(r)` resets `phaseIndex` to 0. The effective
provides for the domain is computed from phase 0's graph only — it reflects
what the domain contributes to the composed graph at the current phase.

Types provided by later phases are not included in the effective provides
until the domain advances to those phases. If a downstream domain requires
a type that only appears in a later phase, the cascade algorithm will either
trigger fail-fast (if the downstream has no CascadeRecompiler) or cascade
(if it does). When the upstream domain later advances to the phase that
provides the required type, `onReconciliationCycleCompleted` detects the
phase advancement, re-triggers provides-set detection, and cascades to
downstream domains that now have their requirements satisfied.

#### Modified `onReconciliationCycleCompleted()` flow

The existing `onReconciliationCycleCompleted()` advances completed phases
and stores the updated state, but does not recompose, detect provides
changes, or cascade. The modified flow adds these steps:

```java
@Override
public void onReconciliationCycleCompleted(
        String tenancyId, DesiredStateGraph desired, ActualState actual) {
    TenantCompositionState tenantState = tenantStates.get(tenancyId);
    if (tenantState == null) return;

    synchronized (recomposeLock) {
        boolean recomposeNeeded = false;
        TenantCompositionState current = tenantStates.get(tenancyId);
        if (current == null) return;

        for (DomainId domainId : topologicalOrder) {
            DomainPhaseState phaseState = current.phases().get(domainId);
            if (!phaseState.hasLifecycle() || phaseState.isAtFinalPhase()) continue;

            var lc = (CompilationResult.Lifecycle) phaseState.currentResult();
            Phase currentPhase = lc.phases().get(phaseState.phaseIndex());

            DesiredStateGraph domainGraph = phaseState.currentGraph();
            if (currentPhase.completionCondition().isComplete(domainGraph, actual)) {
                current = current.withPhase(domainId, phaseState.withAdvancedPhase());
                recomposeNeeded = true;

                // Detect provides change from phase advancement
                Set<NodeType> newEffective = effectiveProvides(
                    current.phases().get(domainId).currentGraph());
                ProvidesChange change = detectProvidesChange(
                    domainId, newEffective, current);
                current = current.withEffectiveProvides(domainId, newEffective);

                if (!change.isEmpty()) {
                    current = cascadeRecompilation(
                        domainId, change, current, tenancyId, actual, graphFactory);
                    // cascade may advance further domains — recompose covers all
                }
            }
        }

        if (recomposeNeeded) {
            tenantStates.put(tenancyId, current);
            DesiredStateGraph composed = recompose(tenancyId, current);
            updateDesired.accept(tenancyId, CompilationResult.single(composed));
        }
    }
}
```

Key differences from the current implementation:
- **Topological order iteration.** Phase advancement now iterates in
  `topologicalOrder` (not arbitrary map order), ensuring upstream domains
  advance before their dependents. This matters when multiple domains
  advance in the same reconciliation cycle — an upstream advancement may
  cascade to a domain that is also due for advancement.
- **Provides-change detection.** After advancing each domain, computes
  new `effectiveProvides` and detects changes against the previous value.
- **Cascade.** If the new phase introduces or removes node types, cascade
  fires to affected downstream domains.
- **Recompose + updateDesired.** When any advancement occurs, the
  composed graph is regenerated and applied. The current implementation
  only stores the updated state without recomposing — this is a
  pre-existing gap that this spec corrects.

## 6. Integration with handleReplan()

### 6.1 Modified flow

```java
public Optional<CompilationResult> handleReplan(...) {
    synchronized (recomposeLock) {
        // ... existing recompiler iteration ...
        if (result.isPresent()) {
            current = current.withPhase(domainId,
                current.phases().get(domainId).withResult(result.get()));

            // Detect provides change against previous effective provides
            Set<NodeType> newEffective =
                effectiveProvides(current.phases().get(domainId).currentGraph());
            ProvidesChange change = detectProvidesChange(domainId, newEffective, current);

            if (!change.isEmpty()) {
                // cascade returns updated immutable state with all
                // downstream changes threaded through
                current = cascadeRecompilation(
                    domainId, change, current, tenancyId, actual, factory);
            }

            // Update effective provides for trigger domain
            current = current.withEffectiveProvides(domainId, newEffective);

            // Commit state + recompose + apply — atomic success path
            tenantStates.put(tenancyId, current);
            DesiredStateGraph composed = recompose(tenancyId, current);
            updateDesired.accept(tenancyId, CompilationResult.single(composed));

            return result;
        }
    }
}
```

The `updateDesired()` call applies the composed graph (including all
cascade results) to the downstream lifecycle/reconciliation infrastructure.
The engine receives this callback at construction — in CDI environments
this delegates to `LifecycleManager.updateDesired()`; in runtime-core
tests it can be a no-op or test double.

```java
public CrossDomainCompositionEngine(
        DesiredStateGraphFactory graphFactory,
        ReconciliationEventEmitter eventEmitter,  // nullable
        Consumer<CloudEvent> cloudEventSink,      // nullable
        BiConsumer<String, CompilationResult> updateDesired) { ... }
```

**Atomicity.** The entire operation — trigger domain recompilation,
cascade, recompose, and updateDesired — is atomic. If any step fails
(a `CascadeRecompiler` throws, a fail-fast fires, or a provides-conflict
is detected), `tenantStates.put()` is never reached. The global state
is unchanged — the trigger domain's recompilation is also discarded.

This is an intentional safety property: a downstream domain's inability
to handle an upstream change vetoes the upstream change itself. The
`SituationRecompiler`'s result is discarded even though it was valid for
its own domain. This ensures the composed graph is always consistent —
either all domains agree on the new state, or nothing changes. Domain
implementors should be aware that a cascade-blocking downstream domain
prevents upstream situation response entirely, not just the cascade.

### 6.2 Lock scope

The entire cascade runs within the existing `recomposeLock`. This is
correct because:
- Cascade modifies `TenantCompositionState` (needs serialization)
- Cascade may trigger multiple domain recompilations (atomic update)
- The lock scope is per-engine (not per-tenant), which is the existing
  constraint — cascade does not change this

### 6.3 Return value and caller contract

`handleReplan()` returns the original triggering domain's `CompilationResult`
as a signal that recompilation occurred. The composed result (including all
cascade changes) is applied internally via `updateDesired()` — the caller
does not need to recompose or call `LifecycleManager.updateDesired()`.

This is consistent with the parent spec §5.6.1 and keeps cascade as an
internal implementation detail. The caller's contract is unchanged: call
`handleReplan()`, check the return value to know if recompilation happened.
When composition is active, the caller MUST NOT independently call
`lifecycleManager.updateDesired()` — the engine handles this.

## 7. CloudEvents

Two events for observability:

### 7.1 CascadeTriggeredData

Emitted when a provides-set change is detected and cascade begins:

```java
public record CascadeTriggeredData(
    String tenancyId,
    String triggerDomainId,
    Set<String> addedTypes,
    Set<String> removedTypes,
    int affectedDomainCount
) {}
```

Event type: `io.casehub.desiredstate.composition.cascade-triggered`

### 7.2 CascadeCompletedData

Emitted when cascade finishes (success or fail-fast):

```java
public record CascadeCompletedData(
    String tenancyId,
    String triggerDomainId,
    List<String> recompiledDomains,
    boolean failedFast,
    String failureReason
) {}
```

Event type: `io.casehub.desiredstate.composition.cascade-completed`

### 7.3 CascadeDomainRecompiledData

Emitted for each individual domain that is cascade-recompiled:

```java
public record CascadeDomainRecompiledData(
    String tenancyId,
    String triggerDomainId,
    String recompiledDomainId,
    Set<String> addedTypes,
    Set<String> removedTypes,
    boolean recompilerReturnedResult,
    boolean providesChanged
) {}
```

Event type: `io.casehub.desiredstate.composition.cascade-domain-recompiled`

This enables operational debugging of individual cascade steps: which
domain was recompiled, what types triggered it, whether the recompiler
adapted (returned a result), and whether the adaptation changed the
domain's own provides set (potentially cascading further).

### 7.4 Event emission

Events follow the existing `ReconciliationLoop` pattern of two
components: `ReconciliationEventEmitter` (pure builder, returns
`CloudEvent` objects) and `Consumer<CloudEvent>` sink (publisher).
Both are nullable constructor parameters:

```java
public CrossDomainCompositionEngine(
        DesiredStateGraphFactory graphFactory,
        ReconciliationEventEmitter eventEmitter,  // nullable
        Consumer<CloudEvent> cloudEventSink,      // nullable
        BiConsumer<String, CompilationResult> updateDesired) { ... }
```

The engine publishes events via:
```java
if (eventEmitter != null && cloudEventSink != null) {
    cloudEventSink.accept(eventEmitter.cascadeTriggered(data));
}
```

If either the emitter or the sink is null, events are silently dropped.

`ReconciliationEventEmitter` gains three new methods:
- `cascadeTriggered(CascadeTriggeredData)` → CloudEvent
- `cascadeDomainRecompiled(CascadeDomainRecompiledData)` → CloudEvent
- `cascadeCompleted(CascadeCompletedData)` → CloudEvent

In Quarkus CDI (`runtime/`), the `ReconciliationEventEmitter` bean and
`Consumer<CloudEvent>` sink (the same instance used by `ReconciliationLoop`)
are passed to the engine via its CDI producer. In runtime-core tests,
both are null (or test spies).

## 8. TenantCompositionState Changes

### 8.1 Effective provides tracking

`TenantCompositionState` gains a `Map<DomainId, Set<NodeType>> effectiveProvides`
field. This tracks the actual provides set per domain per tenant, which may
differ from `DomainRegistration.provides()` after recompilation.

```java
record TenantCompositionState(
    Map<DomainId, DomainPhaseState> phases,
    Map<DomainId, Set<NodeType>> effectiveProvides
) {
    TenantCompositionState withEffectiveProvides(DomainId id, Set<NodeType> provides) {
        var copy = new LinkedHashMap<>(effectiveProvides);
        copy.put(id, Set.copyOf(provides));
        return new TenantCompositionState(phases, Map.copyOf(copy));
    }
}
```

### 8.2 Initialization

`initTenantState()` initializes `effectiveProvides` by extracting node
types from each domain's initial graph — not from the static
`DomainRegistration.provides()` declaration:

```java
public TenantCompositionState initTenantState() {
    Map<DomainId, DomainPhaseState> phases = new LinkedHashMap<>();
    Map<DomainId, Set<NodeType>> effective = new LinkedHashMap<>();
    for (DomainId id : topologicalOrder) {
        var reg = domainConfigs.get(id);
        var phaseState = new DomainPhaseState(reg.compilationResult(), 0);
        phases.put(id, phaseState);
        effective.put(id, effectiveProvides(phaseState.currentGraph()));
    }
    return new TenantCompositionState(Map.copyOf(phases), Map.copyOf(effective));
}
```

The graph is ground truth for change detection. The declaration is a
contract hint used for startup validation (§4.2 of parent spec). If the
initial graph contains node types beyond the declared provides (e.g., a
monitoring sidecar), initializing from the declaration would cause
spurious cascade triggers on the first recompilation — the extra types
would be detected as "added" even though they were present all along.

### 8.3 Cross-domain edge recalculation

After cascade completes, `addCrossDomainEdges()` must use the effective
provides (from `TenantCompositionState`) rather than the static
`DomainRegistration.provides()`. Currently `addCrossDomainEdges()` builds
a `providerOf` map from `domainConfigs.provides()` — this must change to
use `tenantState.effectiveProvides()`. The method already receives
`TenantCompositionState` as a parameter, so the fix is straightforward:
replace `domainConfigs.get(id).provides()` with
`tenantState.effectiveProvides().get(id)` in the `providerOf` loop.

## 9. Test Strategy

### 9.1 Unit tests (runtime-core)

In `CrossDomainCompositionEngine` tests:

1. **No change** — domain recompilation with same NodeTypes → no cascade
2. **Added type** — domain adds a NodeType → downstream domain with requires
   on the new type gets cascade
3. **Removed type** — domain removes a NodeType → downstream domain requiring
   it gets cascade (with CascadeRecompiler) or fail-fast (without)
4. **Transitive** — A removes type → B cascade-recompiles and also changes
   provides → C gets cascade
5. **No-op termination** — B cascade-recompiles but provides unchanged → C
   not cascaded
6. **Fail-fast** — domain without CascadeRecompiler, broken requires → error
7. **CascadeRecompiler returns empty** — domain tolerates change → no error,
   no further cascade
8. **Multiple downstream** — two domains both require the changed type →
   both get cascade
9. **Diamond convergence** — A→B, A→C, B→D, C→D: A changes types,
   cascade through B and C, D receives aggregated changes from both
   upstream paths — no change dropped
10. **Phase advancement cascade** — domain A has lifecycle phases,
    phase 0 provides {X}, phase 1 provides {X, Y}. Domain B requires {Y}.
    After A advances to phase 1, cascade triggers to B
11. **Duplicate-provider rejection** — CascadeRecompiler returns graph
    with node types already provided by another domain → error with
    descriptive message

### 9.2 Integration tests (runtime/)

CDI-wired test with multiple domains, verifying cascade triggers through
the full `handleReplan()` → `recompose()` path.

## 10. Modules Affected

| Module | Change |
|--------|--------|
| `runtime-core/` | `CascadeRecompiler`, `CascadeContext`, `ProvidesChange` (new types). `CrossDomainCompositionEngine` (cascade logic). `TenantCompositionState` (effective provides). CloudEvent data records |
| `runtime-core/` | `DomainRegistration` (optional cascadeRecompiler field + builder method) |
| `runtime/` | CDI test for integration coverage |
| `api/` | `DesiredStateEventTypes` — new cascade event type constants |

No changes to `runtime-spring/` — Spring auto-configuration delegates to
the same runtime-core engine.

## 11. Non-Goals

- **GoalCompiler re-invocation** (#296): this design does not re-invoke
  `GoalCompiler.compile()` for cascade. `CascadeRecompiler` is a separate,
  lighter SPI that receives the change context. Full GoalCompiler
  integration is a potential future evolution.
- **Cross-domain `SituationRecompiler` cascade** (#297): cross-domain
  recompilers (§5.6.3) already receive the full composed graph and can
  handle cross-domain concerns directly. Cascade is for domain-scoped
  recompilers whose output affects other domains.
- **Automatic provides-set reconciliation** (#298): the engine does not
  auto-heal when provides change — it cascades to give domains the
  opportunity to adapt. If no domain adapts and requires are broken,
  it fails fast.
- **Situation-resolution cascade** (#301): `SituationRecompiler.situationResolved()`
  can also return a `CompilationResult` that changes provides sets.
  Cascade detection for this path is deferred — `situationResolved()`
  has a default empty implementation and is a less common path.
  Depends on #300.

## References

- `runtime-core/.../composition/CrossDomainCompositionEngine.java` — handleReplan(), recompose(), addCrossDomainEdges()
- `runtime-core/.../composition/DomainRegistration.java` — provides, requires, builder
- `runtime-core/.../composition/TenantCompositionState.java` — immutable tenant state
- `runtime-core/.../composition/DomainPhaseState.java` — withResult()
- `goal/core/.../GoalInvalidationEngine.java` — forward cascade pattern (D2 reference)
- `docs/specs/issue-140-cross-domain-orchestration/2026-09-13-cross-domain-orchestration-design.md` §5.6.2 — original deferral
- `docs/specs/issue-140-cross-domain-orchestration/decisions.md` D10 — cascade detection decision
- casehubio/casehub-desiredstate#141 — this issue
- casehubio/casehub-desiredstate#140 — parent design issue
