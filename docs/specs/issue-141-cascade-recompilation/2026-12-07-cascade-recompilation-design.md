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

Compare against the domain's `DomainRegistration.provides()`. The difference
yields two sets:

- **added**: types in the new graph not in the declared provides
- **removed**: types in the declared provides not in the new graph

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

The `effectiveProvides` map is initialized from `DomainRegistration.provides()`
at `initTenantState()` and updated after each recompilation (situation-triggered
or cascade-triggered). Detection compares against the tenant-level effective
provides, not the static registration.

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
    DomainId upstreamDomainId,
    Set<NodeType> addedTypes,
    Set<NodeType> removedTypes,
    DesiredStateGraph currentDomainGraph,
    String tenancyId
) {}
```

The downstream domain receives:
- Which upstream domain changed
- What types were added/removed
- Its own current graph (not the composed graph)
- The tenant ID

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

### 4.4 Contract

- Returns `Optional.empty()` if the domain can tolerate the upstream change
  without recompilation (e.g., the removed types were not actually used)
- Returns `Optional.of(result)` with a new `CompilationResult` adapted to the
  upstream change
- The recompiler MUST NOT modify the upstream domain's graph — it only controls
  its own domain's output
- If the recompiler throws, the cascade is aborted and the exception propagates
  to the caller

## 5. Cascade Execution

### 5.1 Algorithm

After detecting a provides-set change for domain D:

```
cascade(triggerDomain, initialChange, tenantState):
    visited = {triggerDomain}
    // Map: domain → ProvidesChange from its upstream trigger
    pending = {}
    for each downstream domain of triggerDomain
        whose requires ∩ (initialChange.added ∪ initialChange.removed) ≠ ∅:
        pending[domain] = initialChange

    for domain in topologicalOrder:  // stable iteration over all domains
        if domain not in pending: continue
        if domain in visited: continue
        visited.add(domain)

        upstreamChange = pending[domain]
        affectedTypes = domain.requires ∩ (upstreamChange.added ∪ upstreamChange.removed)
        if affectedTypes is empty: continue

        if domain has no CascadeRecompiler:
            if any required type is no longer provided by any domain:
                throw IllegalStateException (fail-fast)
            continue

        context = CascadeContext(upstreamChange.domainId,
                                 upstreamChange.added, upstreamChange.removed,
                                 domain.currentGraph, tenancyId)
        result = domain.cascadeRecompiler.recompile(context, factory)

        if result is present:
            update domain's DomainPhaseState with new result
            update domain's effectiveProvides
            newChange = detect provides change for domain
            if newChange is not empty:
                for each downstream domain of domain
                    whose requires ∩ (newChange.added ∪ newChange.removed) ≠ ∅:
                    pending[downstream] = newChange

        // If result is empty: domain tolerates the change, no cascade
```

The algorithm iterates in topological order over all registered domains,
processing only those in the `pending` map. This ensures each domain is
visited at most once, in the correct order relative to its upstream
dependencies. When a domain's recompilation produces its own provides-set
change, its downstream domains are added to `pending` with the new change
context — they will be reached later in the topological iteration.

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
a `NodeType` that the domain requires, and no other domain provides that
type, the engine throws `IllegalStateException` with a descriptive message:

```
Domain 'deployment' requires NodeType 'k8s-namespace' but upstream domain
'infra' removed it during recompilation and domain 'deployment' has no
CascadeRecompiler to adapt. Register a CascadeRecompiler or ensure the
upstream domain's recompilation preserves required types.
```

This preserves the original §5.6.2 behavior as the default — cascade
handling is opt-in.

## 6. Integration with handleReplan()

### 6.1 Modified flow

```java
public Optional<CompilationResult> handleReplan(...) {
    synchronized (recomposeLock) {
        // ... existing recompiler iteration ...
        if (result.isPresent()) {
            current = current.withPhase(domainId,
                current.phases().get(domainId).withResult(result.get()));

            // NEW: detect provides change
            ProvidesChange change = detectProvidesChange(domainId, result.get(), current);
            if (!change.isEmpty()) {
                current = cascadeRecompilation(domainId, change, current, tenancyId, factory);
            }

            // Update effective provides in tenant state
            current = current.withEffectiveProvides(domainId,
                effectiveProvides(current.phases().get(domainId).currentGraph()));

            tenantStates.put(tenancyId, current);
            return result;
        }
    }
}
```

### 6.2 Lock scope

The entire cascade runs within the existing `recomposeLock`. This is
correct because:
- Cascade modifies `TenantCompositionState` (needs serialization)
- Cascade may trigger multiple domain recompilations (atomic update)
- The lock scope is per-engine (not per-tenant), which is the existing
  constraint — cascade does not change this

### 6.3 Return value

`handleReplan()` returns the original triggering domain's `CompilationResult`,
not the cascade's output. The caller (e.g., `DesiredStateReplanDispatch`)
recomposes from the updated `TenantCompositionState` — the cascade results
are reflected in the state, not the return value.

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

### 7.3 Event emission

Events are emitted via the existing `ReconciliationEventEmitter` pattern.
The composition engine receives an optional event emitter at construction
(or via setter injection in CDI). If no emitter is configured, events are
silently dropped (composition engine works in runtime-core, which has no
CDI dependency).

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

`initTenantState()` initializes `effectiveProvides` from each domain's
`DomainRegistration.provides()`.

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

- **GoalCompiler re-invocation**: this design does not re-invoke
  `GoalCompiler.compile()` for cascade. `CascadeRecompiler` is a separate,
  lighter SPI that receives the change context. Full GoalCompiler
  integration is a potential future evolution.
- **Cross-domain `SituationRecompiler` cascade**: cross-domain recompilers
  (§5.6.3) already receive the full composed graph and can handle
  cross-domain concerns directly. Cascade is for domain-scoped recompilers
  whose output affects other domains.
- **Automatic provides-set reconciliation**: the engine does not auto-heal
  when provides change — it cascades to give domains the opportunity to
  adapt. If no domain adapts and requires are broken, it fails fast.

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
