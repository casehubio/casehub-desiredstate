# Design: Repository Dependency Cycle Resolution — engine#1420

## Problem

Engine and desiredstate have a repository-level dependency cycle:
- **engine → desiredstate:** `goal-adapter` depends on `goal-core` and `goal-resolver`
- **desiredstate → engine:** `engine-adapter` depends on `engine-api`, `engine-common`, `engine-flow`

CI doesn't notice — each repo resolves the other's published snapshots. But a from-source workspace build has no valid build order: neither repo can build first.

## Design Principles

1. **Desiredstate is foundation-tier.** It defines SPIs and provides defaults. Zero engine dependencies.
2. **Engine provides enhanced implementations** via classpath activation. Bridges belong in engine.
3. **Planners are pluggable.** GoalPlanner is an SPI — 1..N implementations on the classpath, selected at runtime via CDI priority.

## Solution

Two changes, independent of each other:

### 1. Move engine-adapter from desiredstate to engine

**What moves:** 6 source files from `desiredstate/engine-adapter/` to a new `engine/desiredstate-adapter/` module:

| Class | SPI it implements | Purpose |
|-------|------------------|---------|
| `CaseTransitionExecutor` | `TransitionExecutor` | Generates cases with Worker(Workflow) phases for transitions |
| `DesiredStateDispatch` | — | Callable dispatch for `desiredstate:dispatch` |
| `DesiredStateReplanDispatch` | — | Callable dispatch for `desiredstate:replan` |
| `DesiredStateExecutionContext` | — | Record carrying graph context |
| `DesiredStateExecutionRegistry` | — | Registry for execution contexts |
| `TransitionWorkflowGenerator` | — | Builds workflow definitions from transition plans |

**Dependencies of the moved module:** `desiredstate-api`, `desiredstate-runtime-core`, `desiredstate-runtime` (for LifecycleManager, SituationRecompilerEngine). Heavy but correct — this is an optional bridge module only used in apps running both engine and desiredstate.

**Tests move with the code.** Existing tests in `desiredstate/engine-adapter/src/test/` relocate to `engine/desiredstate-adapter/src/test/`.

**After the move:** desiredstate has zero engine dependencies. Build order becomes: platform → desiredstate → engine.

### 2. Extract goal-api from goal-core

**New module:** `desiredstate/goal/api` containing the SPI types engine needs:

| Type | Kind | External deps |
|------|------|--------------|
| `GoalPlanner` | interface | none |
| `GoalDefinition` | record | `HumanGating` (desiredstate-api), `ResolvedStep` (platform-yaml-step) |
| `GoalRequirement` | sealed interface | none |
| `GoalRegistry` | interface | none |
| `GoalStateEvaluator` | interface | none |
| `ResolvedGoal` | record | none |
| `ResolvedGoalGraph` | record | none |
| `GoalPlanningException` | exception | none |

**goal-api dependencies:** `desiredstate-api` (for HumanGating), `platform-yaml-step-core` (for ResolvedStep). Both are lightweight API-only artifacts.

**goal-core becomes:** implementation module depending on goal-api. Retains `InMemoryGoalRegistry`, `ConditionProbe`, `AchieveAction`, and other non-SPI types.

**Engine's goal-adapter** changes its dependency from `goal-core` to `goal-api`. Engine tests that use `InMemoryGoalRegistry` or `BackwardChainingGoalPlanner` add `goal-core`/`goal-resolver` as test-scope dependencies.

## Resulting Build Order

```
platform (yaml-step-core, yaml-plugin-api, etc.)
  ↓
desiredstate (api, goal/api, goal/core, goal/resolver, runtime-core, runtime, ...)
  ↓
engine (goal-adapter → goal/api, desiredstate-adapter → runtime)
```

No cycle. desiredstate builds completely before engine. Engine modules declare the depth they need.

## Scope

### In scope
- Move 6 source files + tests from `desiredstate/engine-adapter/` to `engine/desiredstate-adapter/`
- Create `desiredstate/goal/api/` module, move 8 types from `goal/core`
- Update all pom.xml dependency declarations in both repos
- Update `desiredstate/goal/core/pom.xml` to depend on `goal/api`
- Update `engine/goal-adapter/pom.xml` to depend on `goal-api` instead of `goal-core`
- Verify full build: platform → desiredstate → engine
- Update CLAUDE.md module tables in both repos

### Out of scope
- Repo splits (decided against — module separation is sufficient)
- Moving HumanGating out of desiredstate-api
- Changing GoalPlanner SPI contract
- Spring-side wiring changes (no Spring equivalent of engine-adapter exists)

## Backward Compatibility

- **Maven coordinates change:** `casehub-desiredstate-engine` (engine-adapter) becomes `casehub-engine-desiredstate` or similar. Any downstream project depending on the old coordinate needs updating. Currently no external consumers — only internal.
- **goal-core users unaffected:** goal-core gains a dependency on goal-api and re-exports its types transitively. Existing code depending on goal-core compiles unchanged.
- **goal-api is additive:** engine's goal-adapter narrows its dependency from goal-core to goal-api, but this is an internal build change, not an API break.

## Known Limitations

- `DesiredStateReplanDispatch` couples engine to `desiredstate-runtime` internals (LifecycleManager, SituationRecompilerEngine, ReconciliationLoop). This is accepted — it's an optional bridge module for apps running both. A future refactor could extract these interactions behind an SPI.
- `GoalDefinition` in goal-api still depends on `HumanGating` from desiredstate-api. Accepted — desiredstate-api is lightweight and engine already needs it.

## References

- [engine#1420](https://github.com/casehubio/engine/issues/1420) — issue
- `engine/goal-adapter/pom.xml` — current engine → desiredstate dependency
- `desiredstate/engine-adapter/pom.xml` — current desiredstate → engine dependency
- `desiredstate/goal/core/` — types to split into goal-api
- `desiredstate/engine-adapter/src/main/java/` — 6 source files to move
