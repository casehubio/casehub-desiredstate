# GoalResolutionStore SPI Design

**Issue:** casehubio/casehub-desiredstate#278
**Consumer:** casehubio/casehub-connectors#407
**Date:** 2026-12-05

## Problem

The goal framework is stateless. Planners (backward chaining, GOAP) compute
resolution choices from scratch every time. When a capability has multiple
providers, planners pick by priority with no memory of prior selections.

This causes two problems:

1. **In connectors:** the `GoalStateEvaluator` in `McpServerBeans` checks
   credential existence to determine satisfaction. Goals appear satisfied
   from previous sessions without user confirmation — infrastructure readiness
   is conflated with user intent.

2. **For planners generally:** backward chaining and GOAP cannot remember
   which candidates they selected across sessions. Every plan is computed
   from scratch even when the user has already committed to specific
   choices. There is no "optional durable planning" — no way for a planner
   to persist resolution state.

## Design

### GoalResolutionStore SPI

A new SPI in `casehub-desiredstate-goal-api` for recording which goals
have been resolved and what they resolved to. The store is keyed by goal
name — the common identifier across all planners.

```java
package io.casehub.desiredstate.goal;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;

public interface GoalResolutionStore {
    void store(String goalName, Resolution resolution);
    Optional<Resolution> resolve(String goalName);
    void clear(String goalName);
    Map<String, Resolution> all();
}
```

### Resolution Record

Structural intent only — no domain-specific payload. Domain data (credentials,
connector config, GOAP cost metadata) stays in domain-specific stores.

```java
package io.casehub.desiredstate.goal;

import java.time.Instant;

public record Resolution(
        String selectedGoalName,
        Instant resolvedAt,
        String confirmedBy) {

    public Resolution {
        java.util.Objects.requireNonNull(selectedGoalName);
        if (resolvedAt == null) resolvedAt = Instant.now();
    }

    public static Resolution of(String selectedGoalName) {
        return new Resolution(selectedGoalName, Instant.now(), null);
    }

    public static Resolution of(String selectedGoalName, String confirmedBy) {
        return new Resolution(selectedGoalName, Instant.now(), confirmedBy);
    }
}
```

**Fields:**
- `selectedGoalName` — the goal that was chosen (matches `GoalDefinition.name()`)
- `resolvedAt` — when the resolution was made
- `confirmedBy` — who confirmed the choice (nullable — planner auto-picks have no user)

**What Resolution does NOT carry:**
- Connector IDs, credential values, infrastructure details — these belong in
  `ProviderCredentialFacade` or domain-specific stores
- Plan ordering, action sequences, cost calculations — these are planner-internal
  and cheap to recompute
- Scoping metadata (userId, tenantId) — scoping is a decorator concern,
  not part of the storage contract

### InMemoryGoalResolutionStore

Default implementation in `casehub-desiredstate-goal-core`:

```java
package io.casehub.desiredstate.goal;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

public class InMemoryGoalResolutionStore implements GoalResolutionStore {
    private final Map<String, Resolution> store = new ConcurrentHashMap<>();

    @Override
    public void store(String goalName, Resolution resolution) {
        store.put(goalName, resolution);
    }

    @Override
    public Optional<Resolution> resolve(String goalName) {
        return Optional.ofNullable(store.get(goalName));
    }

    @Override
    public void clear(String goalName) {
        store.remove(goalName);
    }

    @Override
    public Map<String, Resolution> all() {
        return Map.copyOf(store);
    }
}
```

Thread-safe via `ConcurrentHashMap`. Follows the existing pattern for
in-memory stores (`InMemoryGoalRegistry`, `InMemoryFaultCountStore`,
`InMemoryExemptionStore`).

### CDI/Spring Wiring

**CDI (goal/runtime):** Add a `@Produces @DefaultBean` method in `GoalRuntimeBeans`:

```java
@Produces
@DefaultBean
@ApplicationScoped
public GoalResolutionStore goalResolutionStore() {
    return new InMemoryGoalResolutionStore();
}
```

**Spring (goal/runtime-spring):** Add a `@Bean @ConditionalOnMissingBean` in
`GoalAutoConfiguration`:

```java
@Bean
@ConditionalOnMissingBean
public GoalResolutionStore goalResolutionStore() {
    return new InMemoryGoalResolutionStore();
}
```

Persistent implementations can override via classpath activation — same
pattern as `JpaFaultCountStore` overriding `DefaultFaultCountStore`.

### Planner Integration

The store is injected into planner implementations via CDI/Spring, **not**
passed through the `GoalPlanner.plan()` method signature. This keeps the
store optional — planners that don't need resolution persistence simply
don't inject it.

**Backward chaining (`GoalResolver`):**

`resolveCapability()` checks the store before picking by priority. If a
resolution exists for a candidate goal and that candidate still provides
the required capability, use it:

```java
private GoalDefinition resolveCapability(GoalRequirement.Capability cap,
                                          GoalRegistry registry,
                                          GoalStateEvaluator state) {
    List<GoalDefinition> providers = registry.findByCapability(cap.name());
    // ... existing sub-qualifier filtering ...

    // Check resolution store first
    if (resolutionStore != null) {
        for (GoalDefinition provider : providers) {
            Optional<Resolution> stored = resolutionStore.resolve(provider.name());
            if (stored.isPresent()) {
                return provider;
            }
        }
    }

    // Fall through to existing priority-based selection
    // ... existing code ...
}
```

**GOAP (`GoalResolver` GOAP path):**

The GOAP path uses stored resolutions to bias action selection. When
building the action list, previously resolved goals get a reduced cost,
making the planner prefer them without skipping them entirely:

```java
static GoapAction toGoapAction(GoalDefinition goal,
                                GoalResolutionStore resolutionStore) {
    // ... existing metadata extraction ...
    double cost = meta.containsKey("cost")
        ? ((Number) meta.get("cost")).doubleValue() : 1.0;

    // Prefer previously resolved goals
    if (resolutionStore != null
            && resolutionStore.resolve(goal.name()).isPresent()) {
        cost = Math.max(0.1, cost * 0.1);
    }

    return new GoapAction(goal.name(), preconditions, effects,
                          cost, benefit, Map.of(), null);
}
```

This preserves D3 (resolved ≠ satisfied) — the planner still plans the
goal but prefers previously resolved candidates. The goal is not skipped.

**Neither planner is required to use the store.** The `GoalPlanner` interface
stays unchanged. The store is an optional enhancement that planners opt into
via their implementation.

## Key Separations

| Concern | Store | Concept |
|---------|-------|---------|
| "Which goal was chosen?" | GoalResolutionStore | Intent |
| "Does the infrastructure work?" | GoalStateEvaluator | Reality |
| "What are the credentials?" | ProviderCredentialFacade | Infrastructure |
| "What is the optimal plan?" | GoalPlanner | Computation |

**Resolved ≠ satisfied.** A goal can be resolved but not satisfied
(selected last session, credentials expired). A goal can be satisfied but
not resolved (infrastructure works, user hasn't confirmed). The evaluator
reports reality; the store records intent.

**Consumer composition:** The connectors `GoalStateEvaluator` in
`McpServerBeans` will be updated to check the resolution store. This is
a consumer-level decision — the SPI itself stays pure. The evaluator
composition logic belongs in `connectors`, not in `goal-api`.

## Scoping

Scoping (per-user, per-tenant, system-wide) is orthogonal to the SPI.
The store contract has no userId or tenantId parameter. Scoping is a
configurable decorator concern:

```java
// Example: tenant-scoped decorator (future work)
public class TenantScopedResolutionStore implements GoalResolutionStore {
    private final Map<String, GoalResolutionStore> perTenant = ...;
    // delegates to per-tenant stores
}
```

This follows the issue's explicit guidance: "Scoping (per-user, per-tenant,
system-wide) is a configurable decorator concern, not part of the storage
contract."

## Module Placement

| Artifact | Module | What |
|----------|--------|------|
| `GoalResolutionStore` | `goal/api` | SPI interface |
| `Resolution` | `goal/api` | Record |
| `InMemoryGoalResolutionStore` | `goal/core` | Default implementation |
| CDI producer | `goal/runtime` | `@DefaultBean` wiring |
| Spring auto-config | `goal/runtime-spring` | `@ConditionalOnMissingBean` |

No new modules. All additions go into existing goal sub-modules following
established patterns.

## Migration

Existing behaviour is preserved. The in-memory store starts empty — no
resolutions exist until a consumer stores one. This means:

- Planners behave exactly as today until resolution-aware code is added
- The connectors evaluator continues using probes until connectors#407
  wires in the store
- No breaking changes to any existing SPI

## References

- `GoalStateEvaluator` — goal/api/src/main/java/io/casehub/desiredstate/goal/GoalStateEvaluator.java
- `GoalPlanner` — goal/api/src/main/java/io/casehub/desiredstate/goal/GoalPlanner.java
- `GoalRegistry.resolutionCandidates()` — goal/api/src/main/java/io/casehub/desiredstate/goal/GoalRegistry.java:17
- `GoalResolver.resolveCapability()` — goal/resolver/src/main/java/io/casehub/desiredstate/goal/resolver/GoalResolver.java:158
- `McpServerBeans.goalStateEvaluator()` — connectors/mcp-server-connectors/src/main/java/io/casehub/connectors/mcp/McpServerBeans.java:120
- `ConditionProbeEvaluator` — goal/probe/src/main/java/io/casehub/desiredstate/goal/probe/ConditionProbeEvaluator.java
- `InMemoryGoalRegistry` — goal/core/src/main/java/io/casehub/desiredstate/goal/InMemoryGoalRegistry.java
- casehubio/casehub-connectors#407 — consumer issue
- Decision review: /Users/mdproctor/reviews/casehub-slots/issue-278-decision-20261205-231052/
