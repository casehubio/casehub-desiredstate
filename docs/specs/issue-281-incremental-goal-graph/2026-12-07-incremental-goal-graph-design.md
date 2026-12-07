# Incremental Goal Graph: Structural Dependency Edges and Change-Driven Invalidation

**Issue:** casehubio/casehub-desiredstate#281
**Date:** 2026-12-07

## Problem

The goal framework evaluates satisfaction independently per goal. When a parent goal's resolution changes (e.g., user picks a different provider for a capability), there is no mechanism to determine which downstream goals are invalidated and need re-evaluation. The setup wizard in connectors (#409) exposed this: changing signal-number leaves "Run setup ✓" green even though the registration is for the old number.

`#@requires` declares ordering (control flow) but carries no invalidation semantics. The framework cannot answer: "if goal A's resolution changes, which downstream goals are still valid?"

This is an incremental graph problem — knowing which parts of a computed graph need rebuilding when an input changes.

## Architecture

### Unified Execution — No Dual Loops

The goal framework is a planning + detection component. The DS runtime is the execution layer. This design preserves that boundary.

When a resolution changes, the goal framework:
1. **Detects** which downstream goals are invalidated (GoalInvalidationEngine)
2. **Re-plans** via GoalResolver.plan() with updated satisfaction state
3. **Delegates execution** to the DS runtime via GoalGraphCompiler → LifecycleManager.updateDesired()

The DS reconciliation loop handles rollback (pruning invalidated nodes) and re-achievement (provisioning new nodes) through its existing TransitionPlan execution with full fault handling, approval gating, and observability. No second repair loop at the goal level.

### Information Flow

Causal link data must survive compilation from goal graph to DS graph. Without this, the DS layer cannot make invalidation-aware decisions.

```
GoalDefinition.outputs          →  GoalOutput(name, type)
GoalRequirement.consumes        →  ConsumedOutput(outputName, impact)
ResolvedGoalGraph.edges         →  GoalEdge(parent, child, requirement)
                                        ↓ GoalGraphCompiler
Dependency(from, to, metadata)  ←  DependencyMetadata(causalLinks)
DesiredStateGraph               →  TransitionPlanner (invalidation-aware diff)
```

Non-goal surfaces (YAML, annotations, bridges, Eidos) emit `Dependency` with null metadata — no regression.

## Data Model

### GoalOutput — Declared outputs on GoalDefinition

A goal declares what values completing it makes available. These are schema declarations, not runtime values.

```java
package io.casehub.desiredstate.goal;

public enum GoalOutputType { STRING, NUMBER, BOOLEAN, OBJECT }

public record GoalOutput(String name, GoalOutputType type) {
    public GoalOutput {
        Objects.requireNonNull(name, "output name must not be null");
        Objects.requireNonNull(type, "output type must not be null");
    }
}
```

**Module:** `goal/api`

`GoalDefinition` gains a new field:

```java
public record GoalDefinition(
        String name,
        // ... existing fields ...
        List<GoalOutput> outputs,     // NEW — declared output values
        // ... existing fields ...
) { ... }
```

**Relationship to `provides`:** `provides` declares capability names for resolution ("I can fulfill sms/send"). `outputs` declares value names for causal links ("I produce a provider name and a phone number"). They serve different resolution paths and are not interchangeable.

### ConsumedOutput and ImpactKind — Causal link data on GoalRequirement

A consuming goal declares which parent outputs it uses and the impact of change.

```java
package io.casehub.desiredstate.goal;

public enum ImpactKind {
    NONE,         // data-flow documentation only — invalidation engine ignores
    DESTRUCTIVE,  // change invalidates the consuming goal unconditionally
    CHECK         // change triggers GoalStateEvaluator re-check on the consumer
}

public record ConsumedOutput(String outputName, ImpactKind impact) {
    public ConsumedOutput {
        Objects.requireNonNull(outputName, "outputName must not be null");
        Objects.requireNonNull(impact, "impact must not be null");
    }
}
```

**Module:** `goal/api`

### GoalRequirement Enrichment

`Named` and `Capability` gain a `consumes` field. Backward-compatible factory methods default to empty consumes.

```java
public sealed interface GoalRequirement {

    record Named(String goalName, List<ConsumedOutput> consumes) implements GoalRequirement {
        public Named {
            Objects.requireNonNull(goalName, "goalName must not be null");
            if (consumes == null) consumes = List.of();
            consumes = List.copyOf(consumes);
        }
    }

    record Capability(String name, String sub, List<ConsumedOutput> consumes) implements GoalRequirement {
        public Capability {
            Objects.requireNonNull(name, "capability name must not be null");
            if (consumes == null) consumes = List.of();
            consumes = List.copyOf(consumes);
        }
    }

    // Backward-compatible factories
    static GoalRequirement named(String goalName) {
        return new Named(goalName, List.of());
    }

    static GoalRequirement named(String goalName, List<ConsumedOutput> consumes) {
        return new Named(goalName, consumes);
    }

    static GoalRequirement capability(String name) {
        return new Capability(name, null, List.of());
    }

    static GoalRequirement capability(String name, String sub) {
        return new Capability(name, sub, List.of());
    }

    static GoalRequirement capability(String name, String sub, List<ConsumedOutput> consumes) {
        return new Capability(name, sub, consumes);
    }
}
```

**Module:** `goal/api`

### Three-Tier Model

The three tiers from the issue emerge naturally from the consumes/impact model:

| Tier | Consumes | Impact | Behavior |
|------|----------|--------|----------|
| 1 — No cascade | Empty `consumes` list | — | Ordering only. Parent is a precondition gate, not a data source. Resolution change has no effect on consumer. |
| 2 — Unconditional cascade | Non-empty `consumes`, all DESTRUCTIVE | DESTRUCTIVE | Any resolution change invalidates the consumer. Consumer is marked unsatisfied, cascade continues to its dependents. |
| 3 — Conditional cascade | Non-empty `consumes`, mixed impacts | CHECK | Resolution change triggers `GoalStateEvaluator.isSatisfied()` on the consumer. If still satisfied, no cascade. If unsatisfied, cascade as DESTRUCTIVE. |

### GoalEdge — Rich edge type on ResolvedGoalGraph

Replaces the lossy `Map<String, Set<String>> dependencies`.

```java
package io.casehub.desiredstate.goal;

public record GoalEdge(String parent, String child, GoalRequirement requirement) {
    public GoalEdge {
        Objects.requireNonNull(parent, "parent must not be null");
        Objects.requireNonNull(child, "child must not be null");
        Objects.requireNonNull(requirement, "requirement must not be null");
    }

    public List<ConsumedOutput> consumes() {
        return switch (requirement) {
            case GoalRequirement.Named n -> n.consumes();
            case GoalRequirement.Capability c -> c.consumes();
        };
    }

    public boolean isStructural() {
        return !consumes().isEmpty()
               && consumes().stream().anyMatch(c -> c.impact() != ImpactKind.NONE);
    }
}
```

**Module:** `goal/api`

### ResolvedGoalGraph Enrichment

```java
public record ResolvedGoalGraph(
        List<ResolvedGoal> goals,
        List<GoalEdge> edges,
        Map<String, List<GoalOutput>> goalOutputs) {

    public ResolvedGoalGraph(List<ResolvedGoal> goals, List<GoalEdge> edges) {
        this(goals, edges, Map.of());
    }

    // Backward-compatible derived view
    public Set<String> dependenciesOf(String goalName) {
        return edges.stream()
                .filter(e -> e.child().equals(goalName))
                .map(GoalEdge::parent)
                .collect(Collectors.toUnmodifiableSet());
    }

    // Forward walk — consumers of a given goal
    public List<GoalEdge> consumersOf(String goalName) {
        return edges.stream()
                .filter(e -> e.parent().equals(goalName))
                .toList();
    }

    public ResolvedGoal findGoal(String goalName) {
        return goals.stream()
                .filter(g -> g.name().equals(goalName))
                .findFirst().orElse(null);
    }

    // ... existing methods (isEmpty, unsatisfied, empty) ...
}
```

**Module:** `goal/api`

## Invalidation Engine

### GoalInvalidationEngine

Detection-only. Walks the enriched graph forward from a changed goal, determines which downstream goals are invalidated, marks them unsatisfied, then triggers re-planning.

```java
package io.casehub.desiredstate.goal;

public class GoalInvalidationEngine {
    private final GoalStateEvaluator stateEvaluator;
    private final GoalResolutionStore resolutionStore;
    private final AtomicBoolean cascadeInProgress = new AtomicBoolean(false);
    private final Queue<String> pendingCascades = new ConcurrentLinkedQueue<>();
    private static final double CASCADE_ABORT_THRESHOLD = 0.5;

    public InvalidationResult invalidate(String changedGoalName,
                                          ResolvedGoalGraph graph) {
        if (!cascadeInProgress.compareAndSet(false, true)) {
            pendingCascades.add(changedGoalName);
            return InvalidationResult.QUEUED;
        }
        try {
            Set<String> invalidated = new LinkedHashSet<>();
            Set<String> visited = new HashSet<>();
            int totalGoals = graph.goals().size();

            cascadeForward(changedGoalName, graph, invalidated, visited, totalGoals);

            // Process any cascades that were queued during this walk
            String queued;
            while ((queued = pendingCascades.poll()) != null) {
                cascadeForward(queued, graph, invalidated, visited, totalGoals);
            }

            // Clear invalidated goals from resolution store
            for (String goalName : invalidated) {
                resolutionStore.clear(goalName);
            }

            return new InvalidationResult(invalidated,
                    invalidated.size() > totalGoals * CASCADE_ABORT_THRESHOLD);
        } finally {
            cascadeInProgress.set(false);
        }
    }

    private void cascadeForward(String goalName, ResolvedGoalGraph graph,
                                 Set<String> invalidated, Set<String> visited,
                                 int totalGoals) {
        if (visited.contains(goalName)) return;
        visited.add(goalName);

        // Abort to full re-plan if cascade is too deep
        if (invalidated.size() > totalGoals * CASCADE_ABORT_THRESHOLD) return;

        for (GoalEdge edge : graph.consumersOf(goalName)) {
            boolean shouldInvalidate = false;

            for (ConsumedOutput consumed : edge.consumes()) {
                switch (consumed.impact()) {
                    case DESTRUCTIVE -> shouldInvalidate = true;
                    case CHECK -> {
                        ResolvedGoal resolved = graph.findGoal(edge.child());
                        if (resolved != null && !stateEvaluator.isSatisfied(resolved.goal())) {
                            shouldInvalidate = true;
                        }
                    }
                    case NONE -> { /* skip */ }
                }
                if (shouldInvalidate) break;
            }

            if (shouldInvalidate) {
                invalidated.add(edge.child());
                cascadeForward(edge.child(), graph, invalidated, visited, totalGoals);
            }
        }
    }
}
```

**Module:** `goal/core` (framework-neutral, no CDI)

### InvalidationResult

```java
public record InvalidationResult(Set<String> invalidatedGoals,
                                   boolean abortedToFullReplan) {
    public static final InvalidationResult QUEUED =
            new InvalidationResult(Set.of(), false);

    public boolean hasInvalidations() {
        return !invalidatedGoals.isEmpty();
    }
}
```

**Module:** `goal/api`

### CDI Trigger — Resolution Change Observer

```java
package io.casehub.desiredstate.goal.runtime;

public record ResolutionChanged(String goalName,
                                 Resolution oldResolution,
                                 Resolution newResolution) {}

@Decorator
@Priority(Interceptor.Priority.APPLICATION)
public class ResolutionChangeDecorator implements GoalResolutionStore {
    @Inject @Delegate
    private GoalResolutionStore delegate;
    @Inject
    private Event<ResolutionChanged> event;
    private static final ThreadLocal<Boolean> SUPPRESS = ThreadLocal.withInitial(() -> false);

    @Override
    public void store(String goalName, Resolution resolution) {
        Optional<Resolution> old = delegate.resolve(goalName);
        delegate.store(goalName, resolution);
        if (!SUPPRESS.get() && old.isPresent()
                && !old.get().selectedGoalName().equals(resolution.selectedGoalName())) {
            event.fire(new ResolutionChanged(goalName, old.get(), resolution));
        }
    }

    public static void suppressCascade(Runnable bulkOperation) {
        SUPPRESS.set(true);
        try { bulkOperation.run(); }
        finally { SUPPRESS.set(false); }
    }

    // delegate remaining methods to @Delegate...
}
```

Uses CDI `@Decorator` with `@Delegate` injection — the standard platform pattern for transparently wrapping an SPI bean. The decorator intercepts `store()` calls, the underlying store implementation is unmodified.

**Module:** `goal/runtime` (CDI wiring tier)

### Invalidation Observer

The observer holds a reference to the last-computed `ResolvedGoalGraph`, updated each time `GoalResolver.plan()` runs. This is the graph the invalidation engine walks.

```java
@ApplicationScoped
public class GoalInvalidationObserver {
    private final GoalInvalidationEngine engine;
    private final GoalResolver resolver;
    private volatile ResolvedGoalGraph lastResolvedGraph;
    // ... other dependencies for re-plan + compile + updateDesired

    public void onResolutionChanged(@Observes ResolutionChanged event) {
        if (lastResolvedGraph == null) return;

        // 1. Detect invalidation
        InvalidationResult result = engine.invalidate(
                event.goalName(), lastResolvedGraph);

        if (!result.hasInvalidations()) return;

        // 2. Re-plan
        ResolvedGoalGraph newGraph = resolver.plan(targetGoal, registry, stateEvaluator);
        lastResolvedGraph = newGraph;

        // 3. Compile and feed to DS runtime
        CompilationResult compiled = goalGraphCompiler.compile(newGraph);
        lifecycleManager.updateDesired(compiled);
    }
}
```

**Module:** `goal/runtime`

**Spring equivalent:** `@EventListener` on `ResolutionChanged` in `goal/runtime-spring`.

## DS API Enrichment

### DependencyMetadata

```java
package io.casehub.desiredstate.api;

public interface DependencyMetadata {
    List<CausalLink> causalLinks();
}

public record CausalLink(String outputName, ImpactKind impact) {
    public CausalLink {
        Objects.requireNonNull(outputName);
        Objects.requireNonNull(impact);
    }
}

public enum ImpactKind { NONE, DESTRUCTIVE, CHECK }
```

**Module:** `api/` (DS foundation)

`ImpactKind` is duplicated as a DS-level enum (not imported from `goal/api`) to avoid a foundation→goal dependency. `GoalGraphCompiler` maps between the two via `valueOf()` — they are structurally identical 3-value enums.

### Dependency Enrichment

```java
public record Dependency(NodeId from, NodeId to, DependencyMetadata metadata) {
    public Dependency(NodeId from, NodeId to) {
        this(from, to, null);
    }

    public Dependency {
        Objects.requireNonNull(from);
        Objects.requireNonNull(to);
    }

    public boolean hasMetadata() {
        return metadata != null;
    }
}
```

**Module:** `api/`

### GoalGraphCompiler Bridge

`GoalGraphCompiler` maps causal link data through compilation:

```java
// For each GoalEdge in ResolvedGoalGraph:
Dependency dep = new Dependency(
    NodeId.of(edge.parent()),
    NodeId.of(edge.child()),
    new GoalDependencyMetadata(edge.consumes())  // maps ConsumedOutput → CausalLink
);
```

**Module:** `goal/adapter-ds`

## YAML Syntax

### Outputs declaration

```yaml
#@goal(signal-number)
#@provides(signal-number)
#@outputs(provider: STRING, number: STRING, credentials: OBJECT)
```

### Consumes on requires

```yaml
#@requires(capability: signal-number, consumes: {provider: DESTRUCTIVE, number: CHECK})
```

For named requirements:
```yaml
#@requires(signal-cli-installed)
```
No consumes = Tier 1 (ordering only, no cascade).

```yaml
#@requires(signal-cli-installed, consumes: {version: DESTRUCTIVE})
```
Consumes with impact = Tier 2/3 depending on impact values.

### GoalYamlParser changes

`resolveRequires()` parses the `consumes:` named argument as a map of `outputName → ImpactKind`. `resolveOutputs()` parses `#@outputs` as a map of `name → GoalOutputType`.

## Module Placement

| Type | Module | Tier |
|------|--------|------|
| `GoalOutput`, `GoalOutputType` | `goal/api` | 1 |
| `ConsumedOutput`, `ImpactKind` (goal) | `goal/api` | 1 |
| `GoalEdge` | `goal/api` | 1 |
| `InvalidationResult` | `goal/api` | 1 |
| `GoalInvalidationEngine` | `goal/core` | 1 |
| `ResolutionChanged` | `goal/runtime` | 2 |
| `ResolutionChangeDecorator` | `goal/runtime` | 2 |
| `GoalInvalidationObserver` | `goal/runtime` | 2 |
| `DependencyMetadata`, `CausalLink`, `ImpactKind` (DS) | `api/` | 1 |
| `GoalDependencyMetadata` | `goal/adapter-ds` | 2 |
| Spring equivalents | `goal/runtime-spring` | 2 |

## Trigger Granularity

The invalidation cascade is triggered by **resolution changes** — when a different provider is selected for a capability requirement. This aligns with the existing `GoalResolutionStore` mutation path.

When a resolution changes, all consumed outputs from the affected provider are considered potentially changed. Per-output `ImpactKind` determines the response:
- DESTRUCTIVE → invalidate immediately
- CHECK → evaluate satisfaction, invalidate if unsatisfied
- NONE → skip

Value comparison (detecting which specific output values changed within the same provider) is a future optimization, not needed for initial delivery.

## Cascade Bounds

- **Re-entrant protection:** `AtomicBoolean` flag prevents re-entrant cascade. Cascades triggered during an active walk are queued and processed after the current walk completes.
- **Depth threshold:** If the cascade invalidates more than 50% of graph nodes (configurable), abort and trigger full re-planning via GoalResolver. Per Fox et al. (2006), replanning from scratch outperforms iterative repair for pervasive cascades.
- **Cycle guard:** The dependency graph is a DAG. A visited-set during cascade walk guards against implementation bugs.

## Migration

Backward compatible throughout:
- `GoalRequirement.named("x")` → empty consumes list (Tier 1 behavior, no cascade)
- `GoalDefinition` with no `outputs` → empty list (no causal link data to track)
- `Dependency(from, to)` → null metadata (non-goal surfaces unaffected)
- `ResolvedGoalGraph` consumers using `dependencies` → `dependenciesOf()` derived view
- Existing GoalResolver behavior unchanged — enrichment is additive

## References

- `GoalRequirement` — goal/api/src/main/java/io/casehub/desiredstate/goal/GoalRequirement.java
- `GoalDefinition` — goal/api/src/main/java/io/casehub/desiredstate/goal/GoalDefinition.java
- `GoalStateEvaluator` — goal/api/src/main/java/io/casehub/desiredstate/goal/GoalStateEvaluator.java
- `GoalResolutionStore` — goal/api/src/main/java/io/casehub/desiredstate/goal/GoalResolutionStore.java
- `GoalResolver` — goal/resolver/src/main/java/io/casehub/desiredstate/goal/resolver/GoalResolver.java
- `ResolvedGoalGraph` — goal/api/src/main/java/io/casehub/desiredstate/goal/ResolvedGoalGraph.java
- `Dependency` — api/src/main/java/io/casehub/desiredstate/api/Dependency.java
- GoalResolutionStore SPI design — docs/specs/issue-278-goal-resolution-store-spi/2026-12-05-goal-resolution-store-design.md
- [SHOPFIXER (Goldman et al., 2024)](https://www.cs.umd.edu/~nau/papers/goldman2024comparative.pdf) — HTN plan repair via causal link graphs
- [Fox et al., 2006](https://cdn.aaai.org/ICAPS/2006/ICAPS06-022.pdf) — Plan stability: replanning vs plan repair
- [Threshold theory of plan commitment (arXiv, 2026)](https://arxiv.org/html/2611.19663) — repair shallow damage, replan deep damage
- [Terraform dependency management](https://build5nines.com/terraform-dependency-management-when-ordering-matters-more-than-you-think/) — ForceNew per-attribute cascade model
- casehubio/casehub-desiredstate#281 — issue
- casehubio/casehub-connectors#409 — setup wizard (downstream consumer)
- casehubio/casehub-connectors#410 — goal chain status cascade (downstream)
