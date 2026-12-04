# GOAP+ Consolidation into Desiredstate

**Date:** 2026-12-04
**Status:** Draft
**Scope:** Cross-project (desiredstate, engine, connectors)
**Parent:** casehubio/casehub-desiredstate#249 — Unified goal/playbook model

## Motivation

The GOAP+ planner in engine and the goal system in desiredstate have been converging.
Desiredstate owns the full goal lifecycle — model, registry, discovery, state evaluation,
and two compilation targets. GOAP+ in engine is a pure A* planner with zero engine
infrastructure coupling. The bridge between them (`EngineGoalPlanner`) already implements
desiredstate's `GoalPlanner` SPI and depends entirely on desiredstate types.

The dependency boundary is artificial. GOAP+ cannot access desiredstate's runtime
evaluation infrastructure (ConditionProbe, GoalRegistry capability resolution,
BackwardChainingGoalPlanner's requires/provides graph). It operates on static metadata
extracted through GoalDefinition fields. This limits it to the same narrow surface that
Embabel's GOAP framework exposes — and Embabel is getting friction from developers
because that surface forces them to think in world-state transitions rather than
goals and capabilities.

Moving GOAP+ into desiredstate:
- Eliminates the artificial engine dependency — GOAP+ has zero engine coupling, and
  the boundary forces adapter gymnastics without providing any isolation benefit
- Enables desiredstate components (connectors, reconciliation) to use GOAP planning
  without depending on engine — currently impossible without a dependency cycle
- Makes engine a pure downstream consumer — one-way dependency for goals
- Eliminates the adapter gymnastics that the 11-issue Adaptive Planning Intelligence
  epic (engine research doc, 2026-08-18) was designed to build bridges for
- Enables future resolution mode (automated vs interactive) — the same goal graph
  could serve both engine's cost-optimised planning and connector setup's user-facing
  choices (see Phase 3, deferrable)

### Embabel comparison

Embabel (Rod Johnson, github.com/embabel/embabel-agent) built GOAP for JVM agents
with strong developer ergonomics (`@Action`, type inference, Spring Boot integration).
The GOAP+ planner was benchmarked against Embabel, and several features were added to
close identified gaps: backward pruning, forward simulation, ternary world state,
dynamic cost computation.

Embabel has the same structural limitation: GOAP is the developer-facing abstraction.
Developers must think in preconditions/effects/world-state. Desiredstate's approach
inverts this — developers declare goals (`@Goal`, `@Achieve`, `@Provides`, `@Requires`,
`@SatisfiedWhen`) and the planner is an implementation detail. GOAP becomes a planning
strategy, not a developer interface.

The consolidation absorbs Embabel's algorithmic strengths (A* with dual optimisation)
into desiredstate's goal infrastructure, achieving what neither system has alone:
developer-friendly goal declarations backed by cost-optimised planning with live state
evaluation.

## Design decisions

### D1: Module placement

**Choice:** New `goal-planner-goap` module under `goal/` in desiredstate, alongside
existing `goal-core`, `goal-resolver`, `goal-api`.

**Alternatives:**
- Fold into `goal-resolver` — simpler module structure, but `goal-resolver` is currently
  a thin module with one class (BackwardChainingGoalPlanner). Adding 7+ classes changes
  its character.
- Separate top-level module — breaks the `goal/` grouping convention.

**Rationale:** Consistent with the existing `goal/` module family. The GOAP planner is
a peer of BackwardChainingGoalPlanner, not a subordinate. Separate module keeps
dependencies clean — consumers that only need backward-chaining don't pull in GOAP.

**Supersedes parent spec D9 and dep-cycle spec principle 2.** The parent spec
(`2026-11-30-goal-playbook-unification-design.md`) D9 placed the engine-goal-adapter
in the engine repo to preserve the tier boundary. The dep-cycle resolution spec
(`2026-12-02-dep-cycle-resolution-design.md`) established principle 2: "Engine provides
enhanced implementations via classpath activation. Bridges belong in engine."

This spec supersedes both. The GOAP planner is not a bridge — it is a pure A* algorithm
with zero engine coupling. After consolidation, `GoapGoalPlanner` is a first-class
`GoalPlanner` implementation in desiredstate, a peer of `BackwardChainingGoalPlanner`,
not an engine bridge reaching into desiredstate. The dep-cycle spec's principle 2 was
correct for genuine bridges (code that adapts between engine and desiredstate
abstractions, like `CaseTransitionExecutor`). It does not apply to planner
implementations that depend entirely on desiredstate types.

The tier boundary is preserved in the correct direction: desiredstate never depends on
engine; engine depends on desiredstate's goal SPI.

**Maven dependencies for `goal-planner-goap`:**

| Dependency | Scope | Why |
|---|---|---|
| `casehub-desiredstate-goal-api` | compile | GoalPlanner SPI, GoalDefinition, GoalRegistry, ResolvedGoalGraph |
| `casehub-desiredstate-goal-resolver` | compile | BackwardChainingGoalPlanner used as fallback for goals without GOAP annotations |
| `quarkus-arc` | provided | `@ApplicationScoped` for Quarkus CDI discovery |

The `goal-resolver` dependency makes `goal-planner-goap` a superset that wraps the
backward-chaining planner. This is intentional — `GoapGoalPlanner.plan()` delegates to
`BackwardChainingGoalPlanner` for goals without GOAP metadata, so the GOAP module is a
drop-in replacement that gracefully degrades.

### D2: Resolution mode

**Choice:** Add `ResolutionMode` to `GoalPlanner` — `AUTOMATED` (cheapest viable path)
vs `INTERACTIVE` (all viable providers for each capability, ranked by cost).

**Alternatives:**
- Separate `GoalPresenter` SPI — adds a new concept for what is fundamentally a planner
  output format choice.
- Always return all options, let caller filter — pushes domain logic into every consumer.

**Rationale:** The planner already evaluates viability and cost. Resolution mode is a
parameter on the planning request, not a separate system. Engine uses AUTOMATED (default).
Connector setup uses INTERACTIVE. The `ResolvedGoalGraph` gains an optional
`alternatives` field for INTERACTIVE results.

### D3: No strategies concept

**Choice:** Do not add `Strategy` as a new type in `GoalDefinition`. Use existing
provides/requires with multiple goals providing the same capability.

**Alternatives:**
- `GoalDefinition.strategies` list — adds OR decomposition as a first-class concept
  inside a single goal. Duplicates what multiple goals providing the same capability
  already express.

**Rationale:** Multiple goals with the same `@provides` capability, each with different
`@requires` and `@cost`, already express alternative paths. The planner evaluates all
viable providers. Adding strategies would create a parallel mechanism to what the
capability graph already does. Connector setup (Signal phone number) models this as
`signal-phone-manual` and `signal-phone-from-provider`, both providing `signal-number`.

### D4: Engine integration tests as showcases

**Choice:** Engine-bound GOAP tests stay in engine and are expanded to demonstrate
the value of the consolidation. New tests show capabilities unlocked by GOAP+ having
access to desiredstate's full infrastructure.

**Alternatives:**
- Move everything, mock engine types in desiredstate — loses the genuine integration
  demonstration.
- Keep tests unchanged, only update imports — misses the opportunity to show best
  practices.

**Rationale:** Engine integration tests become the worked examples of "engine as consumer
of desiredstate's goal system." Expanding them to demonstrate ConditionProbe-backed
planning, capability-graph-aware cost optimisation, and resolution mode selection shows
what the consolidation unlocks that wasn't possible before.

### D5: Examples split

**Choice:** New standalone goal examples in desiredstate (pure goal resolution, no
engine). Engine examples reworked as thin integration demos — engine as consumer of
desiredstate goals.

**Alternatives:**
- All examples in desiredstate — loses engine integration demonstration.
- Mirror in both repos — maintenance burden of two parallel sets.

**Rationale:** Desiredstate examples show the goal model and planner. Engine examples
show how engine benefits from the consolidated goal system. Each repo demonstrates its
own value proposition.

### D6: Dual-framework wiring (Quarkus + Spring)

**Choice:** Follow the existing dual-framework pattern. Quarkus CDI uses
`@ApplicationScoped` on `GoapGoalPlanner` to displace the `@DefaultBean`
producer in `GoalRuntimeBeans`. Spring uses a companion
`goal/planner-goap-spring/` module with `@AutoConfiguration`.

**Spring auto-config class:**

```java
@AutoConfiguration
@AutoConfigureBefore(GoalAutoConfiguration.class)
public class GoapGoalPlannerAutoConfiguration {
    @Bean
    @ConditionalOnClass(name = "io.casehub.desiredstate.goal.planner.goap.GoapGoalPlanner")
    public GoalPlanner goalPlanner() {
        return new GoapGoalPlanner();
    }
}
```

This mirrors the existing `goal/runtime-spring/GoalAutoConfiguration` pattern
where `@ConditionalOnMissingBean` on the default producer yields to any
explicit `GoalPlanner` bean. The `@AutoConfigureBefore` ensures the GOAP bean
is registered before `GoalAutoConfiguration`'s `@ConditionalOnMissingBean`
check runs.

**Rationale:** `@ApplicationScoped` works for Quarkus via bean discovery —
the GOAP planner displaces the `@DefaultBean` producer. Spring ignores Jakarta
CDI annotations entirely; without an auto-config class, Spring apps that add
`goal-planner-goap` to the classpath still get `BackwardChainingGoalPlanner`.
This would silently break the classpath-activation contract.

## What moves

### Source files (engine → desiredstate `goal-planner-goap`)

| Engine source | New location | Changes |
|---------------|-------------|---------|
| `api/.../plan/goap/GoapPlanner.java` | `goal/planner-goap/src/main/.../goap/GoapPlanner.java` | Package rename; return `PlanResult` instead of `List<GoapAction>` (see §GoapPlanner result type) |
| `api/.../plan/goap/GoapAction.java` | Same module | Package rename |
| `api/.../plan/goap/GoapWorldState.java` | Same module | Package rename; remove `openWorld(JsonNode)` (see §openWorld extraction) |
| `api/.../plan/goap/Condition.java` | Same module | Package rename |
| `api/.../plan/goap/CostFunction.java` | Same module | Package rename |
| `api/.../plan/goap/PlannerConfig.java` | Same module | Package rename |
| `goal-adapter/.../EngineGoalPlanner.java` | Same module, renamed `GoapGoalPlanner` | Package rename, class rename, remove engine package prefix |

New package: `io.casehub.desiredstate.goal.planner.goap`

#### openWorld extraction

`GoapWorldState.openWorld(com.fasterxml.jackson.databind.JsonNode)` converts engine's
working-layer `JsonNode` into a `GoapWorldState`. This is engine-specific conversion
logic — it iterates `fieldNames()`, checks `isNull()`/`isBoolean()`, and converts to
`Condition` values. Moving it to foundation-tier `goal-planner-goap` would couple that
module to `jackson-databind` solely to serve three engine callers.

**Decision:** Remove `openWorld(JsonNode)` from `GoapWorldState`. Add a static factory
`GoapWorldStateFactory.fromJsonNode(JsonNode)` in engine's planning module. The three
callers — `ExpectationValidator`, `GoapDecompositionStrategy`, `GoapRepairStrategy` —
update to call the engine-local factory. `GoapWorldState` moves as a pure data structure
with `closedWorld()`, `with()`, and the record constructor.

#### GoapPlanner result type

`GoapPlanner.plan()` currently returns `List<GoapAction>` — an empty list in three
indistinguishable cases: goal already satisfied (success), max iterations exceeded
(timeout), and search space exhausted (infeasible). After consolidation, more consumers
call the GOAP planner, making silent failure more dangerous.

**Decision:** Replace `List<GoapAction>` with a richer result type:

```java
public record PlanResult(List<GoapAction> actions, PlanOutcome outcome, int iterations) {
    public enum PlanOutcome { SATISFIED, PLANNED, TIMEOUT, INFEASIBLE }

    public boolean succeeded() { return outcome == SATISFIED || outcome == PLANNED; }
}
```

- `SATISFIED`: goal conditions already met, no actions needed
- `PLANNED`: found a plan, `actions` is non-empty
- `TIMEOUT`: exceeded `PlannerConfig.maxIterations`, log a warning with the goal conditions
  and iteration count
- `INFEASIBLE`: search space exhausted, no path exists

`GoapGoalPlanner` checks `outcome` and applies a deterministic failure policy:

| Outcome | Action |
|---|---|
| `SATISFIED` | Return empty resolved graph — goal already met, no actions needed |
| `PLANNED` | Construct resolved graph from the action plan |
| `TIMEOUT` | Log warning (goal conditions, iteration count, `maxIterations` config), then fall back to `BackwardChainingGoalPlanner` — the bounded A* exhausted its iteration budget, but the unbounded backward-chaining planner traverses the dependency graph directly in O(G) and always terminates |
| `INFEASIBLE` | Propagate as `GoalPlanningException` with goal conditions and available action names — the entire search space was exhausted, so no algorithm can find a path with these actions |

Falling back on INFEASIBLE would mask GOAP metadata modeling errors (incorrect
preconditions/effects that prevent a valid path). If A* exhausts the search space,
backward-chaining operates on the same goal graph and cannot discover a path that
doesn't exist. TIMEOUT is different: the path may exist but the iteration budget
was insufficient to find it.

**Mode preservation on fallback:** On TIMEOUT, `GoapGoalPlanner` passes the caller's
original `ResolutionMode` to `BackwardChainingGoalPlanner`. After Phase 3, the fallback
planner supports INTERACTIVE mode (priority-based ranking) and CAN honor the request.
The result graph's `mode` field reflects the mode the fallback planner actually used —
not a downgraded value. Setting `mode` to `AUTOMATED` on fallback would be incorrect
because the fallback planner CAN produce INTERACTIVE results (with provider alternatives
ranked by priority instead of cost).

#### Fallback planner — direct construction is correct

`GoapGoalPlanner` creates `BackwardChainingGoalPlanner` via `new BackwardChainingGoalPlanner()`.
This is correct in all phases because `BackwardChainingGoalPlanner` is stateless — zero
fields, zero constructor parameters. Its `plan()` method receives `GoalRegistry` and
`GoalStateEvaluator` as parameters; INTERACTIVE mode (Phase 3) is an algorithm change
using the same parameters, not a dependency change. A directly-constructed instance is
behaviorally identical to a CDI-injected one.

This matches the existing pattern in both `GoalRuntimeBeans.goalPlanner()` and
`GoalAutoConfiguration.goalPlanner()`, which both use `new BackwardChainingGoalPlanner()`.
It is also consistent with D6's no-arg construction model for `GoapGoalPlanner`.

**Jackson dependency extraction:** `GoapWorldState.openWorld(com.fasterxml.jackson.databind.JsonNode)`
is an engine-specific factory method used exclusively by engine classes (`GoapDecompositionStrategy`,
`GoapRepairStrategy`, `ExpectationValidator`). Before moving `GoapWorldState`, this method is
removed and replaced with a static utility in engine (e.g.,
`GoapWorldStateFactory.fromJsonNode(JsonNode)` in `planning-core/`). This keeps
`jackson-databind` out of the GOAP module. The `closedWorld(Map<String, Boolean>)` factory
and all other methods move unchanged.

**CaseDefinition decoupling:** `CaseDefinition.goapActions` (engine-api) directly uses
`List<GoapAction>`. Since `GoapAction` moves to desiredstate, this field must be decoupled
before removal. This is one of the more complex pre-move tasks — it touches the builder,
the annotation processor chain, the JSON schema, and multiple test files.

**Blast radius** (49 references across engine):

| Category | Files | What changes |
|---|---|---|
| `CaseDefinition` field + builder | `CaseDefinition.java` (field:226, getter:749, setter:752, Builder field:892, Builder.goapActions():1329, Builder.goapAction():1335, build():1442) | Field type changes from `List<GoapAction>` to `List<CaseGoapActionSpec>` |
| Annotation runtime | `CaseDescriptor.java:34`, `CaseDefinitionRecorder.java` (5 refs: 225, 228, 243, 273, 283) | `GoapActionDescriptor` → `CaseGoapActionSpec` conversion replaces `GoapActionDescriptor` → `GoapAction` conversion |
| Annotation deployment | `EngineAnnotationsProcessor.java` (8 refs: 178, 225, 371, 372, 380, 381, 441, 536) | Processor builds `CaseGoapActionSpec` instead of `GoapActionDescriptor` where it touches GOAP actions |
| JSON schema (generated) | `CaseDefinitionSpec.java` | Regenerated from updated JSON schema definition — field type changes automatically |
| Integration tests | `GoapEmptyPlanIntegrationTest`, `GoapCostOrderingIntegrationTest`, `GoapRerouteIntegrationTest`, `GoapGuardIntegrationTest`, `GoapStrategyIntegrationTest`, `AdaptiveStrategyIntegrationTest`, `EventLogMetadataValidationIntegrationTest` (3 refs), `ExpectedEffectResolverTest` (2 refs) | `.goapActions(List.of(...))` calls change from `GoapAction` to `CaseGoapActionSpec` |
| Other tests | `CaseDefinitionYamlMapperGoapTest`, `SpecExpansionTest` | YAML mapping and schema validation tests update to `CaseGoapActionSpec` |
| Example | `GoapContractReviewCase.java` | DSL example updates to `CaseGoapActionSpec` builder |

**Conversion chain:** `EngineAnnotationsProcessor` → `CaseGoapActionSpec` (annotation
processing) or YAML mapper → `CaseGoapActionSpec` (YAML parsing). The planning module
converts `CaseGoapActionSpec` → `GoapAction` at planning time, where it already has the
desiredstate GOAP dependency. `GoapActionDescriptor` in `annotations/runtime` may be
retained as-is (it describes annotation metadata, not the GOAP type) — the recorder
converts `GoapActionDescriptor` → `CaseGoapActionSpec` → builder, and the planning
module converts `CaseGoapActionSpec` → `GoapAction`.

### Test files — portable (move to desiredstate)

| # | Test class | Changes needed |
|---|-----------|----------------|
| 1 | `GoapPlannerTest` | Package rename only |
| 2 | `GoapActionTest` | Package rename only |
| 3 | `GoapWorldStateTest` | Package rename only |
| 4 | `ConditionTest` | Package rename only |
| 5 | `PlannerConfigTest` | Package rename only |
| 6 | `EngineGoalPlannerTest` → `GoapGoalPlannerTest` | Package + class rename |
| 7 | `EngineGoalPlannerCdiTest` → `GoapGoalPlannerCdiTest` | Package + class rename, adjust CDI producer |
| 8 | `GoapContractReviewCaseTest` | Rework: parse GoalDefinition YAML instead of CaseDefinition |

### Test files — engine-bound (stay in engine, update imports)

| # | Test class | What it tests | Showcase opportunity |
|---|-----------|---------------|---------------------|
| 9 | `GoapEmptyPlanIntegrationTest` | Engine case lifecycle with GOAP | Demonstrate fallback to backward-chaining |
| 10 | `GoapCostOrderingIntegrationTest` | Cost-ordered execution | Show ConditionProbe-backed dynamic costs |
| 11 | `GoapGuardIntegrationTest` | GOAP with guards | Show live state evaluation during planning |
| 12 | `GoapRerouteIntegrationTest` | Rerouting with GOAP | Show replanning with updated capability graph |
| 13 | `GoapStrategyIntegrationTest` | Decomposition strategy selection | Show portfolio strategy (GOAP → LLM fallback) |
| 14 | `GoapRepairStrategyTest` | Plan repair using GOAP | Show repair using capability resolution |
| 15 | `GoapCostEnricherTest` | CBR → GOAP cost enrichment | Unchanged — CBR is engine-specific |
| 16 | `GoapPlanningStrategyTest` | Dispatch-time GOAP | Show GoalRegistry-backed action discovery |
| 17 | `GoapDecompositionStrategyTest` | Decomposition pipeline | Show GOAP using resolved goal graph |
| 18 | `GoapAnnotatedCaseTest` | Annotation scanning | Show annotation → GoalDefinition → GOAP pipeline |

**Scope note:** The "Showcase opportunity" column describes aspirational enhancements
enabled by the consolidation, not committed deliverables. Phase 4 step 5 ("Expand
engine integration tests to demonstrate consolidation benefits") is best-effort scope —
the consolidation itself (Phases 1–3) is the deliverable. Showcase expansions will be
tracked as separate GitHub issues during implementation.

### Examples

**New desiredstate examples:**

| Example | Demonstrates |
|---------|-------------|
| `examples/goal-goap/` | Pure GOAP+ goal resolution — multiple goals with costs, the planner finds optimal path. No engine. |
| `examples/goal-interactive/` | INTERACTIVE resolution mode — multiple providers for same capability, all viable options returned. Connector setup pattern. |

**Reworked engine examples:**

| Example | Before | After |
|---------|--------|-------|
| `examples/goap-annotated/` | Engine-centric GOAP annotations | Engine case using desiredstate `@Goal` annotations, GOAP+ planner activated via classpath |
| `examples/goap-dsl/` | Engine-centric DSL | Engine case with GoalDefinition-based planning, showing engine as consumer |
| `examples/yaml/goap-contract-review.yaml` | Engine YAML with GOAP actions block | Engine YAML referencing desiredstate goal YAML, showing layered composition |

## What stays in engine

### Planning module GOAP classes (update imports only)

These implement engine SPIs and bridge to GOAP types. They change dependency from
`casehub-engine-api` (goap package) to `casehub-desiredstate-goal-planner-goap`.

- `GoapDecompositionStrategy` — wires GOAP as a `DecompositionStrategy`
- `GoapPlanningStrategy` — wires GOAP for dispatch-time planning
- `AdaptivePlanningStrategy` — extends `GoapPlanningStrategy` with execution tracking and replan limits
- `GoapCostEnricher` — enriches GOAP costs from CBR traces
- `GoapRepairStrategy` — uses GOAP for plan repair

### Engine's own goal model (untouched)

Engine's `Goal`, `GoalKind`, `GoalBasedCompletion`, `GoalFormation`, `GoalRevision`,
`GoalAbandonment` are about case lifecycle — when a case's goal is reached, what to
do next. This is a different concept from desiredstate's `GoalDefinition` (which is
about declaring desired outcomes and planning how to achieve them). No changes.

### Engine's desiredstate-adapter (untouched)

`CaseTransitionExecutor`, `DesiredStateDispatch`, etc. — these translate
TransitionPlans into case-backed workflow execution. Heavy engine coupling.
Execution concern, not planning concern.

## Engine cleanup

1. Decouple `CaseDefinition.goapActions` from `GoapAction` (see Jackson dependency extraction above)
2. Extract `GoapWorldState.openWorld(JsonNode)` to engine-side `GoapWorldStateFactory`
3. Remove `engine/api/src/main/java/io/casehub/engine/plan/goap/` package (6 classes)
4. Remove `engine/goal-adapter/` module entirely
5. Remove `engine/api/src/test/java/io/casehub/engine/plan/goap/` package (5 test classes)
6. Add `casehub-desiredstate-goal-planner-goap` dependency to `engine/planning-core/pom.xml`
   (5 source files: `GoapDecompositionStrategy`, `GoapPlanningStrategy`,
   `AdaptivePlanningStrategy`, `GoapCostEnricher`, `GoapRepairStrategy`)
   and to `engine/planning/pom.xml` (test-scope, for 10 test files)
7. Update GOAP imports in 5 planning-core source files and 10 planning test files
   from `io.casehub.engine.plan.goap` to `io.casehub.desiredstate.goal.planner.goap`
8. Update `ExpectationValidator` in `runtime-core/` (uses `GoapWorldState` and `Condition`)
9. Update `CaseDefinitionYamlMapperGoapTest` in `api/` test (uses `GoapAction`)
10. Update `engine/pom.xml` to remove `goal-adapter` from `<modules>`

## New capability: Resolution mode

### API

```java
public enum ResolutionMode {
    AUTOMATED,
    INTERACTIVE
}
```

`GoalPlanner` SPI — the mode-aware method becomes the primary abstract method:

```java
public interface GoalPlanner {
    default ResolvedGoalGraph plan(String targetGoal, GoalRegistry registry,
        GoalStateEvaluator state) {
        return plan(targetGoal, registry, state, ResolutionMode.AUTOMATED);
    }

    ResolvedGoalGraph plan(String targetGoal, GoalRegistry registry,
        GoalStateEvaluator state, ResolutionMode mode);
}
```

The mode-aware `plan()` is abstract — every `GoalPlanner` implementation must handle
`ResolutionMode` explicitly. The 3-arg convenience method delegates with `AUTOMATED`,
preserving source compatibility for existing callers. This prevents silent degradation:
an implementation cannot ignore the mode parameter because it must implement the 4-arg
method to compile.

### AUTOMATED mode (default)

Current behaviour — planner returns the optimal resolved graph. GOAP selects
cheapest viable path. BackwardChainingGoalPlanner selects highest-priority provider.

### INTERACTIVE mode

For each capability requirement where multiple goals provide it:
1. Evaluate viability of each provider (check `@requires` via GoalStateEvaluator)
2. Rank by cost or priority (see ranking order below)
3. Return all viable providers in `ResolvedGoalGraph.alternatives`

#### Capability resolution in GoapGoalPlanner

The existing `EngineGoalPlanner.collectDeps()` and `toGoapAction()` only handle
`GoalRequirement.Named` — `GoalRequirement.Capability` requirements are silently
skipped. `BackwardChainingGoalPlanner` already handles both via `resolveCapability()`.
The consolidation must close this gap: `GoapGoalPlanner` must handle `Capability`
requirements to support the motivating Signal connector example.

Design for capability resolution in the GOAP planner:
- `collectDeps()` handles `GoalRequirement.Capability` by calling
  `registry.findByCapability()`, filtering by sub-capability if present, and
  recursing into each provider's requirements
- Each provider goal becomes a separate `GoapAction` in the action set
- The A* planner evaluates all providers simultaneously and finds the globally
  optimal combination — this is the core advantage over `BackwardChainingGoalPlanner`,
  which greedily selects one provider
- For INTERACTIVE mode, all viable providers are reported in `alternatives`
  regardless of which one the A* planner selected

#### Ranking order

**`GoapGoalPlanner` INTERACTIVE ranking:**
1. Viable providers first (viable=true before viable=false)
2. Cost ascending (from GOAP `#@cost(N)` metadata; default 1.0 when absent)
3. Priority descending (from `GoalDefinition.priority`; higher = more preferred)
4. Name ascending (alphabetical tie-breaker for determinism)

**`BackwardChainingGoalPlanner` INTERACTIVE ranking:**
1. Viable providers first
2. Priority descending (`GoalDefinition.priority` — higher = more preferred;
   `InMemoryGoalRegistry.findByCapability()` already sorts by priority descending)
3. Name ascending

`AlternativeProvider.cost` is populated from GOAP `#@cost(N)` metadata when present,
or defaults to `1.0` when absent. `AlternativeProvider.priority` comes directly from
`GoalDefinition.priority`. Callers receive both values and can decide their own
display order if needed.

**Note:** `BackwardChainingGoalPlanner` does not read GOAP cost metadata. This
preserves the parent spec's guarantee that `goal-resolver` ignores GOAP fields
(cost, effects). Cost-based ranking in INTERACTIVE mode requires `GoapGoalPlanner`.

`ResolvedGoalGraph` gains two new fields (Phase 3 — deferrable):

```java
public record ResolvedGoalGraph(
    List<ResolvedGoal> goals,
    Map<String, Set<String>> dependencies,
    Map<String, List<AlternativeProvider>> alternatives,
    ResolutionMode mode
) {
    // Convenience constructor for AUTOMATED mode — all existing call sites unchanged
    public ResolvedGoalGraph(List<ResolvedGoal> goals, Map<String, Set<String>> dependencies) {
        this(goals, dependencies, Map.of(), ResolutionMode.AUTOMATED);
    }

    public record AlternativeProvider(
        GoalDefinition goal, boolean viable, double cost, int priority, String reason) {}
}
```

`alternatives` is empty (`Map.of()`) in AUTOMATED mode. In INTERACTIVE mode it
contains all providers for each capability, with viability status, cost, and priority.
The `mode` field records the resolution mode actually used — callers can verify they
received what they asked for. The UI layer (connector setup) renders alternatives as
cards.

The 2-arg convenience constructor produces an AUTOMATED-mode graph with empty
alternatives. All ~12 existing constructor call sites (across `BackwardChainingGoalPlanner`,
`ResolvedGoalGraphTest`, `GoalPreFlightAdapterTest`, `ResolvedGoalGraph.empty()`)
continue to compile unchanged. Only `GoalPlanner` implementations need the full
4-arg constructor when producing INTERACTIVE results.

### Connector integration

**Note:** `connectorSetupStatus()` does not exist in the current codebase — this is new
API, not an update to an existing method. Phase 5 creates this entry point in the
connectors repo. The concrete class, method signatures, and integration points will be
designed during Phase 5 implementation, informed by the actual connector setup architecture.

The connector setup entry point delegates to the goal planner with `INTERACTIVE` mode.
For Signal's phone number capability:

```yaml
# signal-phone-manual.yaml
#@goal(signal-phone-manual)
#@provides(signal-number)
#@description("Enter a phone number manually")
#@cost(1)
satisfied-when:
  - field-present: number
achieve:
  - prompt-field: number

# signal-phone-from-provider.yaml
#@goal(signal-phone-from-provider)
#@provides(signal-number)
#@description("Select from a configured SMS provider")
#@cost(2)
#@requires(capability: sms, sub: receive)
satisfied-when:
  - field-present: number
achieve:
  - select-number:
      capability: number-info
      filter: {capabilities: SMS}
```

`signal-registered` requires `capability: signal-number`. The planner finds both
goals, evaluates viability (manual is always viable; provider requires SMS
capability), and returns both as alternatives. The UI renders them as cards.

## Implementation phases

### Phase 1 — Module creation and code move

1. Extract `GoapWorldState.openWorld(JsonNode)` to engine-side `GoapWorldStateFactory`
2. Decouple `CaseDefinition.goapActions` from `GoapAction` type (complex — touches
   CaseDefinition builder, annotation processors, JSON schema, ~12 test files; see
   §CaseDefinition decoupling blast radius)
3. Create `goal/planner-goap` module with pom.xml (deps: `goal-api`, `goal-resolver`)
4. Move 6 source classes with package rename
5. Move `EngineGoalPlanner` → `GoapGoalPlanner` with rename
6. Move 8 portable test files
7. Verify desiredstate builds and tests pass

### Phase 2 — Engine cleanup

1. Remove engine goap package and goal-adapter module
2. Add desiredstate dependency to engine planning module
3. Update imports in engine planning source and test files
4. Verify engine builds and tests pass

### Phase 2b — Spring auto-configuration

1. Create `goal/planner-goap-spring/` module with `GoapGoalPlannerAutoConfiguration`
2. Add Spring Boot auto-configuration entry (`META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports`)
3. Verify Spring-based app gets `GoapGoalPlanner` when `goal-planner-goap-spring` is on classpath

---

**Phases 3–5 are deferrable.** They depend on the consolidation (Phases 1–2) but
can be implemented as follow-up work without blocking the code move. Resolution
mode is an API design that benefits from the consolidation being complete and
validated first. Each phase will be tracked as a separate GitHub issue.

### Phase 3 — Resolution mode (deferrable)

1. Add `ResolutionMode` enum and `AlternativeProvider` record to `goal-api`
2. Add `alternatives` and `mode` fields to `ResolvedGoalGraph` (with 2-arg convenience
   constructor preserving all existing call sites)
3. Flip `GoalPlanner` SPI: make mode-aware `plan(targetGoal, registry, state, mode)` the
   primary abstract method; existing `plan(targetGoal, registry, state)` becomes a default
   method delegating with `AUTOMATED`
4. Add `GoalRequirement.Capability` handling to `GoapGoalPlanner`: `collectDeps()` calls
   `registry.findByCapability()` and recurses into providers; each provider becomes a
   separate `GoapAction` for A* evaluation
5. Implement INTERACTIVE mode in `GoapGoalPlanner` (cost-based ranking with priority
   and name tie-breaking)
6. Implement INTERACTIVE mode in `BackwardChainingGoalPlanner` (priority-based ranking
   with name tie-breaking)
7. Add tests for both planners in both modes, including capability resolution scenarios

### Phase 4 — Examples and showcases (deferrable)

1. Create desiredstate `examples/goal-goap/` (pure GOAP+ resolution)
2. Create desiredstate `examples/goal-interactive/` (resolution mode demo)
3. Rework engine `examples/goap-annotated/` as engine-as-consumer
4. Rework engine `examples/goap-dsl/` as engine-as-consumer
5. Expand engine integration tests to demonstrate consolidation benefits

### Phase 5 — Connector integration (deferrable)

1. Create `connectorSetupStatus()` method in the connectors repo — new method that
   delegates to the goal planner with INTERACTIVE mode to discover and rank setup options
2. Rewrite Signal goal YAMLs as multiple-providers-per-capability pattern
3. Update setup UI to render AlternativeProvider cards

## Dependency flow after consolidation

```
platform
  ↑
desiredstate (goal model + GOAP+ planner + backward-chaining planner)
  ↑              ↑
engine         connectors
(case lifecycle,  (connector setup uses
 planning module   desiredstate's planner
 uses desiredstate's  in INTERACTIVE mode)
 planner)
```

One-way dependency, fan-out. No cycles. Engine and connectors are both direct
consumers of desiredstate's goal system — connectors bypass engine entirely for
goals, depending on `goal-core` + `goal-adapter-playbook` (as defined in the
parent spec).

## References

- `engine/research/2026-08-18-adaptive-planning-intelligence.md` — Embabel comparison,
  11-issue Adaptive Planning Intelligence epic
- `desiredstate/docs/specs/goal-playbook-unification/2026-11-30-goal-playbook-unification-design.md` —
  parent spec establishing the goal model
- `casehubio/casehub-desiredstate#249` — parent issue (unified goal/playbook model)
- `casehubio/engine#1420` — dependency cycle between engine goal-adapter and
  desiredstate engine-adapter (resolved, motivated this consolidation)
- `desiredstate/docs/specs/issue-1420-dep-cycle-goal-adapter/2026-12-02-dep-cycle-resolution-design.md` —
  dep-cycle resolution spec; design principle 2 ("Bridges belong in engine") is
  superseded by D1 of this spec for planner implementations (see D1 rationale)
- Embabel agent framework — github.com/embabel/embabel-agent — Rod Johnson's GOAP
  framework, benchmarked in the Adaptive Planning Intelligence research doc
