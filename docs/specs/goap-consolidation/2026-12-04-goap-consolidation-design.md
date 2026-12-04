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
- Gives the planner access to live state evaluation, capability resolution, and the
  full goal graph
- Makes engine a pure downstream consumer — one-way dependency for goals
- Eliminates the adapter gymnastics that the 11-issue Adaptive Planning Intelligence
  epic (engine research doc, 2026-08-18) was designed to build bridges for
- Enables resolution mode (automated vs interactive) — the same goal graph serves
  both engine's cost-optimised planning and connector setup's user-facing choices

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

## What moves

### Source files (engine → desiredstate `goal-planner-goap`)

| Engine source | New location | Changes |
|---------------|-------------|---------|
| `api/.../plan/goap/GoapPlanner.java` | `goal/planner-goap/src/main/.../goap/GoapPlanner.java` | Package rename |
| `api/.../plan/goap/GoapAction.java` | Same module | Package rename |
| `api/.../plan/goap/GoapWorldState.java` | Same module | Package rename |
| `api/.../plan/goap/Condition.java` | Same module | Package rename |
| `api/.../plan/goap/CostFunction.java` | Same module | Package rename |
| `api/.../plan/goap/PlannerConfig.java` | Same module | Package rename |
| `goal-adapter/.../EngineGoalPlanner.java` | Same module, renamed `GoapGoalPlanner` | Package rename, class rename, remove engine package prefix |

New package: `io.casehub.desiredstate.goal.planner.goap`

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

1. Remove `engine/api/src/main/java/io/casehub/engine/plan/goap/` package (6 classes)
2. Remove `engine/goal-adapter/` module entirely
3. Remove `engine/api/src/test/java/io/casehub/engine/plan/goap/` package (5 test classes)
4. Add `casehub-desiredstate-goal-planner-goap` dependency to `engine/planning/pom.xml`
5. Update imports in 4 planning module source files + 9 planning test files
6. Update `engine/pom.xml` to remove `goal-adapter` from `<modules>`

## New capability: Resolution mode

### API

```java
public enum ResolutionMode {
    AUTOMATED,
    INTERACTIVE
}
```

`GoalPlanner.plan()` gains an overload:

```java
ResolvedGoalGraph plan(String targetGoal, GoalRegistry registry,
    GoalStateEvaluator state, ResolutionMode mode);
```

Default implementation delegates to existing `plan()` with `AUTOMATED` semantics.

### AUTOMATED mode (default)

Current behaviour — planner returns the optimal resolved graph. GOAP selects
cheapest viable path. BackwardChainingGoalPlanner selects highest-priority provider.

### INTERACTIVE mode

For each capability requirement where multiple goals provide it:
1. Evaluate viability of each provider (check `@requires` via GoalStateEvaluator)
2. Rank by cost (if GOAP metadata present) or priority (if not)
3. Return all viable providers in `ResolvedGoalGraph.alternatives`

`ResolvedGoalGraph` gains:

```java
public record ResolvedGoalGraph(
    List<ResolvedGoal> goals,
    Map<String, Set<String>> dependencies,
    Map<String, List<AlternativeProvider>> alternatives  // NEW — capability → providers
) {
    public record AlternativeProvider(
        GoalDefinition goal, boolean viable, double cost, String reason) {}
}
```

`alternatives` is empty in AUTOMATED mode. In INTERACTIVE mode it contains all
providers for each capability, with viability status and cost. The UI layer
(connector setup) renders these as cards.

### Connector integration

`connectorSetupStatus()` delegates to the goal planner with `INTERACTIVE` mode.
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

1. Create `goal/planner-goap` module with pom.xml
2. Move 6 source classes with package rename
3. Move `EngineGoalPlanner` → `GoapGoalPlanner` with rename
4. Move 8 portable test files
5. Verify desiredstate builds and tests pass

### Phase 2 — Engine cleanup

1. Remove engine goap package and goal-adapter module
2. Add desiredstate dependency to engine planning module
3. Update imports in engine planning source and test files
4. Verify engine builds and tests pass

### Phase 3 — Resolution mode

1. Add `ResolutionMode` enum and `AlternativeProvider` record
2. Implement INTERACTIVE mode in `GoapGoalPlanner`
3. Implement INTERACTIVE mode in `BackwardChainingGoalPlanner`
4. Add tests for both planners in both modes

### Phase 4 — Examples and showcases

1. Create desiredstate `examples/goal-goap/` (pure GOAP+ resolution)
2. Create desiredstate `examples/goal-interactive/` (resolution mode demo)
3. Rework engine `examples/goap-annotated/` as engine-as-consumer
4. Rework engine `examples/goap-dsl/` as engine-as-consumer
5. Expand engine integration tests to demonstrate consolidation benefits

### Phase 5 — Connector integration

1. Update `connectorSetupStatus()` to delegate to goal planner with INTERACTIVE mode
2. Rewrite Signal goal YAMLs as multiple-providers-per-capability pattern
3. Update setup UI to render AlternativeProvider cards

## Dependency flow after consolidation

```
platform
  ↑
desiredstate (goal model + GOAP+ planner + backward-chaining planner)
  ↑
engine (case lifecycle, planning module uses desiredstate's planner)
  ↑
connectors (connector setup uses desiredstate's planner in INTERACTIVE mode)
```

One-way dependency. No cycles. Engine and connectors are both consumers of
desiredstate's goal system.

## References

- `engine/research/2026-08-18-adaptive-planning-intelligence.md` — Embabel comparison,
  11-issue Adaptive Planning Intelligence epic
- `desiredstate/docs/specs/goal-playbook-unification/2026-11-30-goal-playbook-unification-design.md` —
  parent spec establishing the goal model
- `casehubio/casehub-desiredstate#249` — parent issue (unified goal/playbook model)
- `casehubio/engine#1420` — dependency cycle between engine goal-adapter and
  desiredstate engine-adapter (resolved, motivated this consolidation)
- Embabel agent framework — github.com/embabel/embabel-agent — Rod Johnson's GOAP
  framework, benchmarked in the Adaptive Planning Intelligence research doc
