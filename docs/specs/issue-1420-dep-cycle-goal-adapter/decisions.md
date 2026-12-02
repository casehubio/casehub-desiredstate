# Decisions — engine#1420: Repository Dependency Cycle

## D1: Direction of the fix — move engine-adapter to engine, not goal-adapter to desiredstate

**Choice:** Move `engine-adapter` (CaseTransitionExecutor, DesiredStateDispatch, DesiredStateReplanDispatch) from desiredstate repo to engine repo. Keep `goal-adapter` (EngineGoalPlanner) in engine where it already lives.

**Alternatives:**
- Move goal-adapter to desiredstate — breaks the cycle but makes desiredstate depend on engine (wrong direction; desiredstate is foundation-tier)
- Move goal-core/resolver to platform — breaks the cycle but adds modules to platform unnecessarily

**Rationale:** Desiredstate is standalone, foundation-tier. It defines SPIs (GoalPlanner, TransitionExecutor) and provides defaults (BackwardChainingGoalPlanner, SimpleTransitionExecutor). Engine provides enhanced implementations via classpath activation. All bridges belong in engine.

**Trade-offs:** Engine gains a module with deep desiredstate-runtime coupling (DesiredStateReplanDispatch). Acceptable because that module is optional — only used in apps that run both engine and desiredstate.

**Sources:** engine#1420 issue body, engine/goal-adapter/pom.xml, desiredstate/engine-adapter/ source analysis

**Exploration:** deep-analysis

**Status:** captured


## D2: Extract goal-api module from goal-core

**Choice:** Create `goal/api` module with the 8 SPI types (GoalPlanner, GoalDefinition, GoalRequirement, GoalRegistry, GoalStateEvaluator, ResolvedGoal, ResolvedGoalGraph, GoalPlanningException). Implementation types (InMemoryGoalRegistry, ConditionProbe, AchieveAction) stay in goal-core.

**Alternatives:**
- Keep goal-core as-is — engine accepts transitive deps (yaml-plugin-api) it doesn't need
- Move HumanGating to goal-api — disruptive; HumanGating is used by DesiredNode and NodeSpec throughout desiredstate-api

**Rationale:** Gives engine a minimal dependency surface. goal-api depends only on desiredstate-api (for HumanGating) and platform-yaml-step (for ResolvedStep in GoalDefinition) — both lightweight API-only modules.

**Trade-offs:** One more module to manage in desiredstate. Justified by cleaner layering.

**Depends on:** D1 (engine depends on desiredstate goal types)

**Sources:** goal-core type analysis, EngineGoalPlanner imports

**Exploration:** quick

**Status:** captured


## D3: Module separation over repo split

**Choice:** Keep desiredstate as one repo. Engine modules declare the depth they need: goal-adapter → goal-api (light), desiredstate-adapter → desiredstate-runtime (heavy, optional).

**Alternatives:**
- Split desiredstate into two repos (foundation vs runtime) — more repos to manage, no clear benefit given Maven module granularity already provides the cuts

**Rationale:** The existing module structure (api, runtime-core, runtime, goal/core, goal/resolver) already provides the right dependency boundaries. Repo splits add coordination overhead without improving the dependency surface.

**Trade-offs:** None significant — this preserves the status quo repo structure.

**Depends on:** D1, D2

**Sources:** desiredstate module structure analysis

**Exploration:** quick

**Status:** captured
