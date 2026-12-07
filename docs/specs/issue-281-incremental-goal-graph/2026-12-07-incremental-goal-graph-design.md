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

Causal link data lives entirely in the goal layer. The invalidation engine consumes it at the goal level before compilation. The DS layer's `Dependency(from, to)` is unchanged — no metadata pushed through compilation.

```
GoalDefinition.outputs          →  GoalOutput(name)
GoalRequirement.consumes        →  ConsumedOutput(outputName, impact)
ResolvedGoalGraph.edges         →  GoalEdge(parent, child, requirement)
GoalInvalidationEngine          ←  walks edges, reads consumes/impact
                                        ↓ GoalGraphCompiler
Dependency(from, to)            ←  unchanged — no metadata
```

Non-goal surfaces (YAML, annotations, bridges, Eidos) emit `Dependency` as-is — no regression.

## Data Model

### GoalOutput — Declared outputs on GoalDefinition

A goal declares what values completing it makes available. These are schema declarations, not runtime values.

```java
package io.casehub.desiredstate.goal;

public record GoalOutput(String name) {
    public GoalOutput {
        Objects.requireNonNull(name, "output name must not be null");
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
    CHECK         // change triggers GoalInvalidationCheck on the consumer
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
| 2 — Unconditional cascade | Non-empty `consumes`, all DESTRUCTIVE | DESTRUCTIVE | Change to any consumed output invalidates the consumer unconditionally. Consumer is marked unsatisfied, cascade continues to its dependents. |
| 3 — Conditional cascade | Non-empty `consumes`, any CHECK | CHECK | Change to a CHECK-consumed output triggers `GoalInvalidationCheck` on the consumer. If the check says invalidated, cascade as DESTRUCTIVE. If not, stop. |

### Resolution Enrichment

`Resolution` gains output values to enable output-level change detection:

```java
public record Resolution(
        String selectedGoalName,
        Map<String, Object> outputValues,  // NEW — current output values
        Instant resolvedAt,
        String confirmedBy) {

    public Resolution {
        Objects.requireNonNull(selectedGoalName, "selectedGoalName must not be null");
        if (outputValues == null) outputValues = Map.of();
        outputValues = Map.copyOf(outputValues);
        if (resolvedAt == null) resolvedAt = Instant.now();
    }

    // Backward-compatible factories
    public static Resolution of(String selectedGoalName) {
        return new Resolution(selectedGoalName, Map.of(), Instant.now(), null);
    }

    public static Resolution of(String selectedGoalName, String confirmedBy) {
        return new Resolution(selectedGoalName, Map.of(), Instant.now(), confirmedBy);
    }

    public static Resolution of(String selectedGoalName, Map<String, Object> outputValues) {
        return new Resolution(selectedGoalName, outputValues, Instant.now(), null);
    }
}
```

**Module:** `goal/api`

Existing callers use `Resolution.of(name)` or `Resolution.of(name, confirmedBy)` — no breaking change. Output values default to empty. When a consumer stores a resolution with output values, the decorator can detect output-level changes.

### Output Value Population

Output values are populated by the **domain consumer** after goal achievement — not by the framework. The framework provides the infrastructure (Resolution record, change detection, cascade engine); the consumer stores the data.

**Data flow:**
1. User selects a provider → consumer stores `Resolution.of("numbrrs-sms", "user-1")` (empty output values)
2. Goal's `achieve` steps execute → provider produces output values
3. Consumer updates the resolution with output values → `resolutionStore.store("signal-number", Resolution.of("numbrrs-sms", Map.of("provider", "numbrrs", "number", "+1234567890")))`
4. Decorator detects output value change → fires `ResolutionChanged` → cascade runs

**When values are stored:** After goal achievement, when the consumer has the actual output values. This matches the existing pattern — `GoalResolutionStore.store()` has zero production call sites in the desiredstate repo. All storage is consumer-initiated (connectors).

**Validation:** Stored output value keys should match `GoalDefinition.outputs` names. The spec does not enforce this at the store level (the store is a dumb key-value map). Validation can be added as a decorator if needed.

**Bootstrap:** On first resolution (no old resolution in store), the decorator does not fire `ResolutionChanged` — there is no old state to compare. The first cascade triggers only on a subsequent resolution change.

### JPA Persistence Changes

The `Resolution` record change requires updates to the JPA persistence layer.

**GoalResolutionEntity** gains an `output_values` JSON column:

```java
@Entity
@Table(name = "ds_goal_resolution")
public class GoalResolutionEntity {
    // ... existing fields ...

    @Column(name = "output_values", columnDefinition = "TEXT")
    @Convert(converter = JsonMapConverter.class)
    String outputValues;  // JSON-serialized Map<String, Object>
}
```

**JPA store changes** (`JpaGoalResolutionStore` and `SpringJpaGoalResolutionStore`):

```java
// store() — persist output values
entity.outputValues = serializeOutputValues(resolution.outputValues());

// toResolution() — reconstruct with output values
private static Resolution toResolution(GoalResolutionEntity entity) {
    return new Resolution(
            entity.selectedGoalName,
            deserializeOutputValues(entity.outputValues),
            entity.resolvedAt,
            entity.confirmedBy);
}
```

**Schema migration:** Add `output_values TEXT` column to `ds_goal_resolution` table, nullable, defaulting to null (empty map on deserialization). No data migration needed — existing rows have no output values.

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

    public boolean causesCascade() {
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

### GoalInvalidationCheck SPI

Change-aware invalidation check for CHECK-tier edges. The invalidation engine calls this when a consumed output with `ImpactKind.CHECK` has changed, passing the specific change context.

```java
package io.casehub.desiredstate.goal;

public interface GoalInvalidationCheck {
    boolean isInvalidated(String goalName,
                          Set<String> changedOutputs,
                          Map<String, Object> oldValues,
                          Map<String, Object> newValues);

    Set<String> handledGoals();
}
```

**Module:** `goal/api`

`handledGoals()` declares which goals this check handles (by goal name). Follows the `NodeProvisioner.handledTypes()` pattern.

### GoalInvalidationCheckRegistry — Per-goal dispatch

Composites per-goal check implementations into a single dispatch point. Follows the `DefaultNodeProvisionerRouter` pattern — builds a routing table from all registered checks at construction.

```java
package io.casehub.desiredstate.goal;

public class GoalInvalidationCheckRegistry {
    private final Map<String, GoalInvalidationCheck> perGoal;

    public GoalInvalidationCheckRegistry(Collection<GoalInvalidationCheck> checks) {
        Map<String, GoalInvalidationCheck> table = new HashMap<>();
        for (GoalInvalidationCheck check : checks) {
            for (String goal : check.handledGoals()) {
                table.put(goal, check);
            }
        }
        this.perGoal = Map.copyOf(table);
    }

    public boolean isInvalidated(String goalName, Set<String> changedOutputs,
                                  Map<String, Object> oldValues,
                                  Map<String, Object> newValues) {
        GoalInvalidationCheck check = perGoal.get(goalName);
        if (check == null) return true;  // conservative: no check registered → invalidate
        return check.isInvalidated(goalName, changedOutputs, oldValues, newValues);
    }
}
```

**Module:** `goal/core`

CDI wiring in `goal/runtime`:

```java
@Produces @ApplicationScoped
GoalInvalidationCheckRegistry invalidationCheckRegistry(Instance<GoalInvalidationCheck> checks) {
    List<GoalInvalidationCheck> all = new ArrayList<>();
    checks.forEach(all::add);
    return new GoalInvalidationCheckRegistry(all);
}
```

Spring wiring in `goal/runtime-spring`: `@Bean @ConditionalOnMissingBean` with `List<GoalInvalidationCheck>` injection, defaulting to empty list if no checks are registered.

This SPI replaces the issue's raw-string `GoalInvalidationCheck(goalName, changedField, oldValue, newValue)` with an outputs-aware design that integrates with the consumes model. The engine provides the set of changed output names and their old/new values — the check decides whether the specific change matters.

### GoalInvalidationEngine

Detection-only. Pure computation — no concurrency mechanism. Serialization is the observer's responsibility.

Walks the enriched graph forward from a changed goal, determines which downstream goals are invalidated based on output-level change detection.

```java
package io.casehub.desiredstate.goal;

public class GoalInvalidationEngine {
    private final GoalInvalidationCheckRegistry checkRegistry;
    private static final double CASCADE_ABORT_THRESHOLD = 0.5;

    public GoalInvalidationEngine(GoalInvalidationCheckRegistry checkRegistry) {
        this.checkRegistry = checkRegistry;
    }

    public InvalidationResult invalidate(String changedGoalName,
                                          Resolution oldResolution,
                                          Resolution newResolution,
                                          ResolvedGoalGraph graph) {
        Set<String> invalidated = new LinkedHashSet<>();
        Set<String> visited = new HashSet<>();
        int totalGoals = graph.goals().size();

        // Determine which outputs changed
        Set<String> changedOutputs = computeChangedOutputs(oldResolution, newResolution);

        cascadeForward(changedGoalName, graph, invalidated, visited, totalGoals,
                       changedOutputs, oldResolution.outputValues(), newResolution.outputValues());

        boolean aborted = invalidated.size() > totalGoals * CASCADE_ABORT_THRESHOLD;
        return new InvalidationResult(invalidated, aborted);
    }

    private Set<String> computeChangedOutputs(Resolution oldRes, Resolution newRes) {
        // Provider change → all outputs are considered changed
        if (!oldRes.selectedGoalName().equals(newRes.selectedGoalName())) {
            Set<String> all = new HashSet<>(oldRes.outputValues().keySet());
            all.addAll(newRes.outputValues().keySet());
            return all;
        }
        // Same provider → compare individual output values
        Set<String> changed = new HashSet<>();
        Set<String> allKeys = new HashSet<>(oldRes.outputValues().keySet());
        allKeys.addAll(newRes.outputValues().keySet());
        for (String key : allKeys) {
            if (!Objects.equals(oldRes.outputValues().get(key),
                                newRes.outputValues().get(key))) {
                changed.add(key);
            }
        }
        return changed;
    }

    private void cascadeForward(String goalName, ResolvedGoalGraph graph,
                                 Set<String> invalidated, Set<String> visited,
                                 int totalGoals,
                                 Set<String> changedOutputs,
                                 Map<String, Object> oldValues,
                                 Map<String, Object> newValues) {
        if (visited.contains(goalName)) return;
        visited.add(goalName);

        if (invalidated.size() > totalGoals * CASCADE_ABORT_THRESHOLD) return;

        for (GoalEdge edge : graph.consumersOf(goalName)) {
            boolean shouldInvalidate = false;

            for (ConsumedOutput consumed : edge.consumes()) {
                if (!changedOutputs.contains(consumed.outputName())) continue;

                switch (consumed.impact()) {
                    case DESTRUCTIVE -> shouldInvalidate = true;
                    case CHECK -> {
                        shouldInvalidate = checkRegistry.isInvalidated(
                                edge.child(), changedOutputs, oldValues, newValues);
                    }
                    case NONE -> { /* skip */ }
                }
                if (shouldInvalidate) break;
            }

            if (shouldInvalidate) {
                invalidated.add(edge.child());
                // Downstream cascade: the invalidated goal's outputs are all
                // considered changed (its state is being cleared)
                ResolvedGoal resolved = graph.findGoal(edge.child());
                Set<String> childOutputNames = resolved != null
                        ? resolved.goal().outputs().stream()
                              .map(GoalOutput::name).collect(Collectors.toSet())
                        : Set.of();
                cascadeForward(edge.child(), graph, invalidated, visited, totalGoals,
                               childOutputNames, Map.of(), Map.of());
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
        if (!SUPPRESS.get() && old.isPresent() && hasChanged(old.get(), resolution)) {
            event.fire(new ResolutionChanged(goalName, old.get(), resolution));
        }
    }

    private static boolean hasChanged(Resolution old, Resolution current) {
        // Provider change → always fire
        if (!old.selectedGoalName().equals(current.selectedGoalName())) return true;
        // Initial population (empty → populated) → not a change, skip
        if (old.outputValues().isEmpty()) return false;
        // Output value change (populated → different values) → fire
        return !old.outputValues().equals(current.outputValues());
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

**Trigger granularity:** The decorator fires on both provider changes (different `selectedGoalName`) and output value changes within the same provider (different `outputValues`). This covers the issue's motivating case — changing signal-number within the same Numbrrs provider.

**ThreadLocal suppression:** `suppressCascade()` is used only for synchronous bulk operations (the observer clearing invalidated resolutions during cascade processing). All `store()` calls within the suppressed block execute on the same thread as the `suppressCascade()` call. If async suppression is needed in the future, replace with a CDI request-scoped flag or store-level flag.

**Module:** `goal/runtime` (CDI wiring tier)

### Invalidation Observer

The observer holds per-tenant context and serializes cascade processing via a single-threaded executor per tenant.

```java
@ApplicationScoped
public class GoalInvalidationObserver {
    @Inject private GoalInvalidationEngine engine;  // receives GoalInvalidationCheckRegistry via CDI
    @Inject private GoalResolver resolver;
    @Inject private GoalRegistry registry;
    @Inject private GoalStateEvaluator stateEvaluator;
    @Inject private GoalGraphCompiler goalGraphCompiler;
    @Inject private LifecycleManager lifecycleManager;
    @Inject private GoalResolutionStore resolutionStore;
    @Inject private DesiredStateGraphFactory graphFactory;

    private final ConcurrentHashMap<String, TenantCascadeContext> tenants =
            new ConcurrentHashMap<>();

    public void registerTenant(String tenancyId, String targetGoal,
                                ResolvedGoalGraph graph) {
        tenants.put(tenancyId, new TenantCascadeContext(
                tenancyId, targetGoal, graph,
                Executors.newSingleThreadExecutor()));
    }

    public void deregisterTenant(String tenancyId) {
        TenantCascadeContext ctx = tenants.remove(tenancyId);
        if (ctx != null) ctx.executor().shutdown();
    }

    public void onResolutionChanged(@Observes ResolutionChanged event) {
        // Find the tenant context that owns this goal
        for (TenantCascadeContext ctx : tenants.values()) {
            if (ctx.lastGraph().findGoal(event.goalName()) != null) {
                ctx.executor().submit(() -> processChange(ctx, event));
                return;
            }
        }
    }

    private void processChange(TenantCascadeContext ctx, ResolutionChanged event) {
        InvalidationResult result = engine.invalidate(
                event.goalName(), event.oldResolution(),
                event.newResolution(), ctx.lastGraph());

        if (!result.hasInvalidations()) return;

        // Suppress cascade events during bulk clear + re-plan
        ResolutionChangeDecorator.suppressCascade(() -> {
            if (result.abortedToFullReplan()) {
                // Full blank-slate re-plan: clear ALL resolutions
                for (ResolvedGoal goal : ctx.lastGraph().goals()) {
                    resolutionStore.clear(goal.name());
                }
            } else {
                // Selective: clear only invalidated resolutions
                for (String goalName : result.invalidatedGoals()) {
                    resolutionStore.clear(goalName);
                }
            }

            // Re-plan with updated resolution state
            ResolvedGoalGraph newGraph = resolver.plan(
                    ctx.targetGoal(), registry, stateEvaluator);
            ctx.updateGraph(newGraph);

            // Compile and feed to DS runtime
            CompilationResult compiled = goalGraphCompiler.compile(newGraph, graphFactory);
            lifecycleManager.updateDesired(ctx.tenancyId(), compiled);
        });
    }

    private static class TenantCascadeContext {
        private final String tenancyId;
        private final String targetGoal;
        private volatile ResolvedGoalGraph lastGraph;
        private final ExecutorService executor;

        TenantCascadeContext(String tenancyId, String targetGoal,
                              ResolvedGoalGraph graph, ExecutorService executor) {
            this.tenancyId = tenancyId;
            this.targetGoal = targetGoal;
            this.lastGraph = graph;
            this.executor = executor;
        }

        String tenancyId() { return tenancyId; }
        String targetGoal() { return targetGoal; }
        ResolvedGoalGraph lastGraph() { return lastGraph; }
        ExecutorService executor() { return executor; }
        void updateGraph(ResolvedGoalGraph graph) { this.lastGraph = graph; }
    }
}
```

**Module:** `goal/runtime`

**Concurrency model:** Each tenant gets a single-threaded executor. Resolution change events are submitted to the tenant's executor. The executor serializes processing — concurrent events for the same tenant queue naturally. No AtomicBoolean/ConcurrentLinkedQueue race.

**Abort threshold semantics:** When the cascade invalidates >50% of graph nodes, `abortedToFullReplan` is true. The observer clears ALL resolutions (blank-slate re-plan) rather than just the invalidated ones. Per Fox et al. (2006), replanning from scratch outperforms iterative repair for pervasive cascades.

**Lifecycle integration:** `LifecycleManager.start()` calls `invalidationObserver.registerTenant()` after planning the initial graph. `LifecycleManager.stop()` calls `invalidationObserver.deregisterTenant()`. The observer is injected into `LifecycleManager` via CDI:

```java
// In LifecycleManager.start():
invalidationObserver.registerTenant(tenancyId, targetGoal, resolvedGraph);

// In LifecycleManager.stop():
invalidationObserver.deregisterTenant(tenancyId);
```

If `registerTenant()` is never called (no goal planning in the application), `onResolutionChanged()` silently drops all events — the loop finds no matching tenant context. This is correct: without goal planning, there is no graph to cascade through.

**Spring equivalent:** `@EventListener` on `ResolutionChanged` in `goal/runtime-spring`.

## YAML Syntax

### Outputs declaration

```yaml
#@goal(signal-number)
#@provides(signal-number)
#@outputs(provider, number, credentials)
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

`resolveRequires()` parses the `consumes:` named argument as a map of `outputName → ImpactKind`. `resolveOutputs()` parses `#@outputs` as a list of output names.

**Parser extension required:** The `consumes:` argument uses nested map syntax (`{key: value, ...}`) within annotation arguments. The current `AnnotationArg` types (`Positional(String)` and `Named(String, String)`) cannot represent this. A new `AnnotationArg.NamedMap(String name, Map<String, String> map)` variant is needed in `casehub-platform/yaml-core`.

## Annotation Surface

### New annotations

```java
package io.casehub.desiredstate.goal.annotation;

@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.TYPE)
public @interface Outputs {
    String[] value();  // output names
}
```

`@Requires` already takes `String[]`. To declare consumes on annotation-based goals, add a companion annotation:

```java
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.TYPE)
@Repeatable(Consumes.List.class)
public @interface Consumes {
    String requirement();           // matches a @Requires entry
    String output();                // consumed output name
    ImpactKind impact() default ImpactKind.DESTRUCTIVE;

    @Retention(RetentionPolicy.RUNTIME)
    @Target(ElementType.TYPE)
    @interface List {
        Consumes[] value();
    }
}
```

### GoalAnnotationScanner changes

`scan()` reads `@Outputs` to populate `GoalDefinition.outputs`. `@Consumes` annotations are grouped by requirement name and mapped to `ConsumedOutput` entries on the corresponding `GoalRequirement`.

```java
Outputs outputs = goalClass.getAnnotation(Outputs.class);
if (outputs != null) {
    builder.outputs(Arrays.stream(outputs.value())
            .map(GoalOutput::new).toList());
}
```

**Module:** `goal/annotations`

## GoalResolver Changes

`GoalResolver.plan()` currently produces `ResolvedGoalGraph(resolved, dependencies)` where `dependencies` is `Map<String, Set<String>>`. This must change to produce `List<GoalEdge>` for the invalidation engine.

**Backward-chaining path** (`buildGraphFromWalk()`): The resolver already has the `GoalRequirement` available when creating dependency entries. Change the walk to build `List<GoalEdge>`:

```java
// Old:
dependencies.computeIfAbsent(goalName, k -> new HashSet<>()).add(depName);

// New — the requirement is available in the switch:
case GoalRequirement.Named named -> {
    edges.add(new GoalEdge(named.goalName(), goalName, named));
    buildGraphFromWalk(named.goalName(), registry, state, visited, resolved, edges);
}
case GoalRequirement.Capability cap -> {
    GoalDefinition provider = resolveCapability(cap, registry, state);
    if (provider != null) {
        edges.add(new GoalEdge(provider.name(), goalName, cap));
        buildGraphFromWalk(provider.name(), registry, state, visited, resolved, edges);
    }
}
```

**GOAP path**: The GOAP action sequence produces a linear chain (C → B → A). For each edge from `previousGoal` to `action.name()`, look up the downstream goal's `GoalDefinition.requires()` to find the matching declared requirement:

```java
String previousGoal = null;
for (GoapAction action : plan) {
    GoalDefinition goal = registry.resolve(action.name()).orElse(null);
    if (goal != null) {
        resolved.add(new ResolvedGoal(goal, false));
        if (previousGoal != null) {
            GoalRequirement matchingReq = findMatchingRequirement(goal, previousGoal, registry);
            edges.add(new GoalEdge(previousGoal, action.name(), matchingReq));
        }
        previousGoal = action.name();
    }
}
```

`findMatchingRequirement()` searches the downstream goal's `requires` list for a `Named` whose `goalName` matches `previousGoal`, or a `Capability` whose resolved provider matches `previousGoal`. If no declared requirement matches (GOAP inferred a dependency not in the goal's `requires`), fall back to `GoalRequirement.named(previousGoal)` with empty consumes (Tier 1 — conservative, no cascade). This preserves declared invalidation semantics for edges that correspond to explicit requirements, while keeping GOAP-inferred edges safe.

Both paths produce `new ResolvedGoalGraph(resolved, edges)` using the two-arg backward-compatible constructor.

## Cascade Depth and CHECK Precision

At the **first cascade level**, CHECK-tier evaluations receive full change context: the specific output names that changed and their old/new values from the `Resolution`. The `GoalInvalidationCheck` can make a precise domain-specific decision.

At **deeper cascade levels**, when a child goal is invalidated and the cascade continues to its dependents, the old and new value maps are empty (`Map.of()`). The check receives the invalidated goal's output names as `changedOutputs` but cannot compare specific values — the goal's resolution is being cleared and no new values exist yet.

This is by design: a deeply-cascaded invalidation means "your parent was invalidated; are you still valid?" The check can answer this by querying infrastructure state directly if needed. The default implementation returns `true` (conservative — treat as invalidated), which means deeper CHECK edges behave as DESTRUCTIVE. This is correct: when a parent is torn down, the conservative assumption is that its dependents are also invalid.

## ForEach Goals and Invalidation

`GoalDefinition.forEach` generates multiple goal instances from a template. When a parent of a forEach goal changes, all generated instances share the same `consumes`/impact declarations from the template. The invalidation engine walks edges by goal name — generated instance names (e.g., `signal-registered-1`, `signal-registered-2`) appear as separate goals in the resolved graph with their own edges. The cascade naturally handles them as independent goals. No special-case logic needed.

## Module Placement

| Type | Module | Tier |
|------|--------|------|
| `GoalOutput` | `goal/api` | 1 |
| `ConsumedOutput`, `ImpactKind` | `goal/api` | 1 |
| `GoalEdge` | `goal/api` | 1 |
| `InvalidationResult` | `goal/api` | 1 |
| `GoalInvalidationCheck` | `goal/api` | 1 |
| `GoalInvalidationCheckRegistry` | `goal/core` | 1 |
| `GoalInvalidationEngine` | `goal/core` | 1 |
| `ResolutionChanged` | `goal/runtime` | 2 |
| `ResolutionChangeDecorator` | `goal/runtime` | 2 |
| `GoalInvalidationObserver` | `goal/runtime` | 2 |
| `@Outputs`, `@Consumes` | `goal/annotations` | 1 |
| Spring equivalents | `goal/runtime-spring` | 2 |

## Trigger Granularity

The invalidation cascade is triggered by **resolution changes** — including both provider changes (different `selectedGoalName`) and output value changes within the same provider (different `outputValues`).

When a provider changes, all consumed outputs from the affected provider are considered changed. When output values change within the same provider, only the specific changed outputs trigger cascade.

Per-output `ImpactKind` determines the response:
- DESTRUCTIVE → invalidate immediately if the consumed output changed
- CHECK → call `GoalInvalidationCheck` to decide if the specific change matters
- NONE → skip

## Cascade Bounds

- **Serialization:** Per-tenant single-threaded executor in the observer. Concurrent resolution changes for the same tenant queue and process sequentially. No re-entrant race.
- **Depth threshold:** If the cascade invalidates more than 50% of graph nodes (configurable), abort and trigger full re-planning via GoalResolver. The observer clears ALL resolutions (blank-slate re-plan) rather than just the invalidated ones. Per Fox et al. (2006), replanning from scratch outperforms iterative repair for pervasive cascades.
- **Cycle guard:** The dependency graph is a DAG. A visited-set during cascade walk guards against implementation bugs.

## Testing Strategy

### Key test scenarios

| Scenario | What it validates |
|----------|-------------------|
| Simple chain invalidation | A→B→C, A changes, B and C invalidated |
| Diamond dependency | A→B, A→C, B→D, C→D — D invalidated once, not twice |
| Mixed impact kinds | DESTRUCTIVE edge cascades, NONE edge skips, CHECK edge calls SPI |
| CHECK passes | CHECK-tier SPI returns false → cascade stops at that edge |
| CHECK fails | CHECK-tier SPI returns true → cascade continues |
| Output-level precision | Only consumed outputs that changed trigger cascade |
| Provider change | Different selectedGoalName → all outputs considered changed |
| Output value change | Same provider, different output values → specific outputs changed |
| Abort threshold | >50% invalidated → abortedToFullReplan=true, observer clears all |
| Observer serialization | Concurrent ResolutionChanged events serialize on executor |
| Suppression during re-plan | Re-plan stores new resolutions without triggering re-entrant cascade |
| ForEach generated instances | Template parent changes → all generated instances evaluated |
| Empty consumes (Tier 1) | No cascade for ordering-only edges |
| No prior resolution | First resolution store → no event (no old resolution) |
| Initial output population | Empty outputValues → populated → no cascade (not a change) |
| Output value reset | Populated → empty → fires cascade (value removal) |

## Migration

API-level backward compatible:
- `GoalRequirement.named("x")` → empty consumes list (Tier 1 behavior, no cascade)
- `GoalDefinition` with no `outputs` → empty list (no causal link data to track)
- `Resolution.of("x")` → empty outputValues (existing callers unchanged)
- `ResolvedGoalGraph` consumers using `dependenciesOf()` → derived view from edges (same return type)
- `Dependency(from, to)` → unchanged (no metadata added to DS layer)
- `GoalInvalidationCheck` — no checks registered → all CHECK edges treated as DESTRUCTIVE (conservative default)

**Breaking changes (internal, mechanical migration):**
- `Resolution` record gains `outputValues` field — the canonical constructor changes from 3 to 4 parameters. Direct `new Resolution(a, b, c)` calls must add the output values parameter. Static factories `Resolution.of(name)` and `Resolution.of(name, confirmedBy)` are unchanged.
- `ResolvedGoalGraph` constructor changes from `(List<ResolvedGoal>, Map<String, Set<String>>)` to `(List<ResolvedGoal>, List<GoalEdge>)`. `GoalResolver` is the primary producer — its edge-building change is detailed in §GoalResolver Changes.
- `GoalResolutionEntity` gains an `output_values` TEXT column — schema migration required (see §JPA Persistence Changes). Nullable column, no data migration.

## Rollback

Declarative rollback actions (YAML `rollback:` block) are deferred to #282. The invalidation engine clears resolutions and triggers re-planning. The DS runtime's `TransitionPlanner` produces deprovision steps for old nodes. `NodeProvisioner.deprovision()` handles cleanup — this is the existing rollback mechanism. #282 adds declarative YAML syntax for specifying rollback actions without writing a Java provisioner.

## References

- `GoalRequirement` — goal/api/src/main/java/io/casehub/desiredstate/goal/GoalRequirement.java
- `GoalDefinition` — goal/api/src/main/java/io/casehub/desiredstate/goal/GoalDefinition.java
- `GoalStateEvaluator` — goal/api/src/main/java/io/casehub/desiredstate/goal/GoalStateEvaluator.java
- `GoalResolutionStore` — goal/api/src/main/java/io/casehub/desiredstate/goal/GoalResolutionStore.java
- `GoalResolver` — goal/resolver/src/main/java/io/casehub/desiredstate/goal/resolver/GoalResolver.java
- `ResolvedGoalGraph` — goal/api/src/main/java/io/casehub/desiredstate/goal/ResolvedGoalGraph.java
- `Dependency` — api/src/main/java/io/casehub/desiredstate/api/Dependency.java
- `GoalAnnotationScanner` — goal/annotations/src/main/java/io/casehub/desiredstate/goal/annotation/GoalAnnotationScanner.java
- `AnnotationArg` — casehub-platform/yaml-core/src/main/java/io/casehub/yaml/core/annotation/AnnotationArg.java
- GoalResolutionStore SPI design — docs/specs/issue-278-goal-resolution-store-spi/2026-12-05-goal-resolution-store-design.md
- [SHOPFIXER (Goldman et al., 2024)](https://www.cs.umd.edu/~nau/papers/goldman2024comparative.pdf) — HTN plan repair via causal link graphs
- [Fox et al., 2006](https://cdn.aaai.org/ICAPS/2006/ICAPS06-022.pdf) — Plan stability: replanning vs plan repair
- [Threshold theory of plan commitment (arXiv, 2026)](https://arxiv.org/html/2611.19663) — repair shallow damage, replan deep damage
- [Terraform dependency management](https://build5nines.com/terraform-dependency-management-when-ordering-matters-more-than-you-think/) — ForceNew per-attribute cascade model
- casehubio/casehub-desiredstate#281 — issue
- casehubio/casehub-desiredstate#282 — declarative rollback (deferred from this spec)
- casehubio/casehub-connectors#409 — setup wizard (downstream consumer)
- casehubio/casehub-connectors#410 — goal chain status cascade (downstream)
