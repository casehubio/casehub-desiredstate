# Dependency Cycle Resolution Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use
> subagent-driven-development (recommended) or executing-plans to
> implement this plan task-by-task. Each task follows TDD
> (test-driven-development) and uses ide-tooling for structural
> editing. Steps use checkbox (`- [ ]`) syntax for tracking.

**Focal issue:** casehubio/engine#1420 — Repository dependency cycle: engine goal-adapter ↔ desiredstate engine-adapter
**Issue group:** engine#1420

**Goal:** Break the repository dependency cycle so desiredstate builds before engine with no circular dependency.

**Architecture:** Two independent changes: (1) extract `goal/api` from `goal/core` in desiredstate giving engine a lightweight SPI dependency, (2) move `engine-adapter` from desiredstate to engine so desiredstate has zero engine dependencies. Build order becomes: platform → desiredstate → engine.

**Tech Stack:** Java 21, Maven, Quarkus CDI

## Global Constraints

- Package names do not change — only module ownership changes
- No SPI contract changes
- Existing tests must pass with zero modifications to test logic (only imports/deps change)
- Desiredstate must build independently with zero engine artifacts
- Use `ide_move_file` for source file moves, `ide_create_file` for new files

---

## Batch 1: Extract goal-api from goal-core [desiredstate builds with new module]

### Task 1: Create goal/api module and move SPI types

**Files:**
- Create: `goal/api/pom.xml`
- Modify: `goal/pom.xml` (add `api` module)
- Modify: `pom.xml` (root — add `casehub-desiredstate-goal-api` to dependencyManagement)
- Move: `../../../goal/api/src/main/java/io/casehub/desiredstate/goal/GoalPlanner.java` → `goal/api/src/main/java/io/casehub/desiredstate/goal/GoalPlanner.java`
- Move: `../../../goal/api/src/main/java/io/casehub/desiredstate/goal/GoalDefinition.java` → `goal/api/...`
- Move: `../../../goal/api/src/main/java/io/casehub/desiredstate/goal/GoalRequirement.java` → `goal/api/...`
- Move: `../../../goal/api/src/main/java/io/casehub/desiredstate/goal/GoalRegistry.java` → `goal/api/...`
- Move: `../../../goal/api/src/main/java/io/casehub/desiredstate/goal/GoalStateEvaluator.java` → `goal/api/...`
- Move: `../../../goal/api/src/main/java/io/casehub/desiredstate/goal/ResolvedGoal.java` → `goal/api/...`
- Move: `../../../goal/api/src/main/java/io/casehub/desiredstate/goal/ResolvedGoalGraph.java` → `goal/api/...`
- Move: `../../../goal/api/src/main/java/io/casehub/desiredstate/goal/GoalPlanningException.java` → `goal/api/...`
- Modify: `goal/core/pom.xml` (add dependency on `casehub-desiredstate-goal-api`)

**Interfaces:**
- Produces: `casehub-desiredstate-goal-api` Maven artifact containing the 8 SPI types

- [ ] **Step 1: Create goal/api/pom.xml**

```xml
<?xml version="1.0" encoding="UTF-8"?>
<project xmlns="http://maven.apache.org/POM/4.0.0"
         xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
         xsi:schemaLocation="http://maven.apache.org/POM/4.0.0 https://maven.apache.org/xsd/maven-4.0.0.xsd">
    <modelVersion>4.0.0</modelVersion>

    <parent>
        <groupId>io.casehub</groupId>
        <artifactId>casehub-desiredstate-goal-parent</artifactId>
        <version>0.4-SNAPSHOT</version>
    </parent>

    <artifactId>casehub-desiredstate-goal-api</artifactId>
    <name>CaseHub Desired State :: Goal :: API</name>
    <description>Goal model SPI types. Lightweight — no CDI, no runtime.</description>

    <dependencies>
        <dependency>
            <groupId>io.casehub</groupId>
            <artifactId>casehub-desiredstate-api</artifactId>
        </dependency>
        <dependency>
            <groupId>io.casehub</groupId>
            <artifactId>casehub-platform-yaml-step-core</artifactId>
        </dependency>
    </dependencies>
</project>
```

Use `ide_create_file` for the pom.xml.

- [ ] **Step 2: Add `api` module to goal parent pom.xml**

In `goal/pom.xml`, add `<module>api</module>` as the first module entry (before `core`), since core will depend on api.

- [ ] **Step 3: Add goal-api to desiredstate root dependencyManagement**

In the root `pom.xml`, add after the `casehub-desiredstate-goal-core` entry (~line 185):

```xml
<dependency>
    <groupId>io.casehub</groupId>
    <artifactId>casehub-desiredstate-goal-api</artifactId>
    <version>${project.version}</version>
</dependency>
```

- [ ] **Step 4: Create goal/api source directory and move 8 types**

```bash
mkdir -p goal/api/src/main/java/io/casehub/desiredstate/goal
```

Move each file using `ide_move_file`:
- `GoalPlanner.java`
- `GoalDefinition.java`
- `GoalRequirement.java`
- `GoalRegistry.java`
- `GoalStateEvaluator.java`
- `ResolvedGoal.java`
- `ResolvedGoalGraph.java`
- `GoalPlanningException.java`

From `goal/core/src/main/java/io/casehub/desiredstate/goal/` to `goal/api/src/main/java/io/casehub/desiredstate/goal/`.

Package stays `io.casehub.desiredstate.goal` — no rename.

- [ ] **Step 5: Add goal-api dependency to goal-core pom.xml**

In `goal/core/pom.xml`, add as first dependency:

```xml
<dependency>
    <groupId>io.casehub</groupId>
    <artifactId>casehub-desiredstate-goal-api</artifactId>
</dependency>
```

This ensures goal-core re-exports the SPI types transitively — existing consumers of goal-core are unaffected.

- [ ] **Step 6: Verify — check goal-api dependency is correct**

`GoalDefinition` imports `HumanGating` from `casehub-desiredstate-api` and `ResolvedStep` from `casehub-platform-yaml-step-core`. Verify both are in goal-api's pom.xml deps. The other 7 types should have zero external imports — verify no compilation error.

Check `goal/core` still has: `InMemoryGoalRegistry.java`, `ConditionProbe.java` (2 files remaining).

- [ ] **Step 7: Build desiredstate**

Run: `./mvn clean install -DskipTests -q`
Expected: BUILD SUCCESS — all modules compile, goal-api is a valid artifact.

- [ ] **Step 8: Run goal module tests**

Run: `./mvn test -pl goal/api,goal/core,goal/resolver,goal/yaml,goal/runtime,goal/probe,goal/adapter-ds,goal/adapter-playbook`
Expected: All tests pass — no regressions.

- [ ] **Step 9: Commit**

```bash
git add goal/api/ goal/core/ goal/pom.xml pom.xml
git commit -m "refactor(#1420): extract goal-api from goal-core — SPI types in lightweight module

8 SPI types (GoalPlanner, GoalDefinition, GoalRequirement, GoalRegistry,
GoalStateEvaluator, ResolvedGoal, ResolvedGoalGraph, GoalPlanningException)
move to goal/api. goal-core retains implementation types and re-exports
goal-api transitively. Refs casehubio/engine#1420"
```

---

## Batch 2: Move engine-adapter from desiredstate to engine [desiredstate has zero engine deps]

### Task 2: Create desiredstate-adapter module in engine and move source files

**Files:**
- Create: `engine/desiredstate-adapter/pom.xml`
- Move (6 source files): from `desiredstate/engine-adapter/src/main/java/io/casehub/desiredstate/engine/` to `engine/desiredstate-adapter/src/main/java/io/casehub/desiredstate/engine/`
  - `CaseTransitionExecutor.java`
  - `DesiredStateDispatch.java`
  - `DesiredStateReplanDispatch.java`
  - `DesiredStateExecutionContext.java`
  - `DesiredStateExecutionRegistry.java`
  - `TransitionWorkflowGenerator.java`
- Move (5 test files): from `desiredstate/engine-adapter/src/test/java/io/casehub/desiredstate/engine/` to `engine/desiredstate-adapter/src/test/java/io/casehub/desiredstate/engine/`
  - `CaseTransitionExecutorTest.java`
  - `DesiredStateDispatchTest.java`
  - `DesiredStateExecutionRegistryTest.java`
  - `DesiredStateReplanDispatchTest.java`
  - `TransitionWorkflowGeneratorTest.java`
- Modify: `engine/pom.xml` (root — add `desiredstate-adapter` module + dependencyManagement entries)
- Delete: `desiredstate/engine-adapter/` (entire module)
- Modify: `desiredstate/pom.xml` (root — remove `engine-adapter` module + dependencyManagement entry)

**Interfaces:**
- Consumes: desiredstate-api, desiredstate-runtime-core, desiredstate-runtime (CDI), engine-api, engine-common, engine-flow, worker-api, work-api, ras-api
- Produces: `casehub-engine-desiredstate` Maven artifact

- [ ] **Step 1: Create engine/desiredstate-adapter/pom.xml**

```xml
<?xml version="1.0" encoding="UTF-8"?>
<project xmlns="http://maven.apache.org/POM/4.0.0"
         xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
         xsi:schemaLocation="http://maven.apache.org/POM/4.0.0 https://maven.apache.org/xsd/maven-4.0.0.xsd">
    <modelVersion>4.0.0</modelVersion>

    <parent>
        <groupId>io.casehub</groupId>
        <artifactId>casehub-engine-parent</artifactId>
        <version>0.4-SNAPSHOT</version>
    </parent>

    <artifactId>casehub-engine-desiredstate</artifactId>
    <name>CaseHub Engine :: Desired State Adapter</name>
    <description>Optional bridge — CaseTransitionExecutor and dispatch registrations for apps running engine + desiredstate.</description>

    <dependencies>
        <dependency>
            <groupId>io.casehub</groupId>
            <artifactId>casehub-desiredstate-api</artifactId>
        </dependency>
        <dependency>
            <groupId>io.casehub</groupId>
            <artifactId>casehub-desiredstate</artifactId>
        </dependency>
        <dependency>
            <groupId>io.casehub</groupId>
            <artifactId>casehub-ras-api</artifactId>
        </dependency>
        <dependency>
            <groupId>io.casehub</groupId>
            <artifactId>casehub-engine-api</artifactId>
        </dependency>
        <dependency>
            <groupId>io.casehub</groupId>
            <artifactId>casehub-worker-api</artifactId>
        </dependency>
        <dependency>
            <groupId>io.casehub</groupId>
            <artifactId>casehub-engine-common</artifactId>
        </dependency>
        <dependency>
            <groupId>io.casehub</groupId>
            <artifactId>casehub-engine-flow</artifactId>
        </dependency>
        <dependency>
            <groupId>io.casehub</groupId>
            <artifactId>casehub-work-api</artifactId>
        </dependency>

        <dependency>
            <groupId>io.quarkus</groupId>
            <artifactId>quarkus-arc</artifactId>
        </dependency>

        <dependency>
            <groupId>io.quarkus</groupId>
            <artifactId>quarkus-junit5</artifactId>
            <scope>test</scope>
        </dependency>
        <dependency>
            <groupId>org.assertj</groupId>
            <artifactId>assertj-core</artifactId>
            <scope>test</scope>
        </dependency>
        <dependency>
            <groupId>io.casehub</groupId>
            <artifactId>casehub-desiredstate-testing</artifactId>
            <scope>test</scope>
        </dependency>
    </dependencies>

    <build>
        <plugins>
            <plugin>
                <groupId>io.smallrye</groupId>
                <artifactId>jandex-maven-plugin</artifactId>
            </plugin>
        </plugins>
    </build>
</project>
```

Verify dependency versions: check the engine root pom.xml `dependencyManagement` for desiredstate artifact versions. If not managed there, they'll come from `casehub-parent`. Add entries to engine root `dependencyManagement` if needed.

- [ ] **Step 2: Add desiredstate-adapter module to engine root pom.xml**

In engine `pom.xml`, add `<module>desiredstate-adapter</module>` in the `<modules>` section (after `goal-adapter`).

Add desiredstate dependency management entries to engine root pom.xml if not already inherited from casehub-parent:

```xml
<dependency>
    <groupId>io.casehub</groupId>
    <artifactId>casehub-desiredstate-api</artifactId>
    <version>${version.io.casehub}</version>
</dependency>
<dependency>
    <groupId>io.casehub</groupId>
    <artifactId>casehub-desiredstate</artifactId>
    <version>${version.io.casehub}</version>
</dependency>
<dependency>
    <groupId>io.casehub</groupId>
    <artifactId>casehub-desiredstate-testing</artifactId>
    <version>${version.io.casehub}</version>
    <scope>test</scope>
</dependency>
```

- [ ] **Step 3: Create directory structure and move source files**

```bash
mkdir -p engine/desiredstate-adapter/src/main/java/io/casehub/desiredstate/engine
mkdir -p engine/desiredstate-adapter/src/test/java/io/casehub/desiredstate/engine
```

Move 6 source files using `ide_move_file` (from desiredstate project to engine project):
- `CaseTransitionExecutor.java`
- `DesiredStateDispatch.java`
- `DesiredStateReplanDispatch.java`
- `DesiredStateExecutionContext.java`
- `DesiredStateExecutionRegistry.java`
- `TransitionWorkflowGenerator.java`

Move 5 test files:
- `CaseTransitionExecutorTest.java`
- `DesiredStateDispatchTest.java`
- `DesiredStateExecutionRegistryTest.java`
- `DesiredStateReplanDispatchTest.java`
- `TransitionWorkflowGeneratorTest.java`

Package stays `io.casehub.desiredstate.engine` — no rename needed.

- [ ] **Step 4: Remove engine-adapter from desiredstate**

In desiredstate root `pom.xml`:
- Remove `<module>engine-adapter</module>` from `<modules>`
- Remove `casehub-desiredstate-engine` from `<dependencyManagement>`

Delete the `desiredstate/engine-adapter/` directory entirely (all files moved).

- [ ] **Step 5: Build desiredstate — verify zero engine deps**

Run from desiredstate: `./mvn clean install -DskipTests -q`
Expected: BUILD SUCCESS — desiredstate compiles without any engine artifact.

Verify: `grep -r "casehub-engine" desiredstate/*/pom.xml` returns nothing.

- [ ] **Step 6: Install desiredstate to slot .m2, then build engine**

Desiredstate must be in the local repo before engine can resolve it.

Run from desiredstate: `./mvn install -DskipTests -q`
Run from engine: `./mvn clean install -DskipTests -q`
Expected: BUILD SUCCESS — engine compiles with the new desiredstate-adapter module.

- [ ] **Step 7: Run desiredstate-adapter tests in engine**

Run from engine: `./mvn test -pl desiredstate-adapter`
Expected: All 5 test classes pass.

- [ ] **Step 8: Commit in both repos**

In desiredstate:
```bash
git add -A
git commit -m "refactor(#1420): remove engine-adapter — moved to engine repo

CaseTransitionExecutor, DesiredStateDispatch, DesiredStateReplanDispatch
and supporting types moved to casehub-engine-desiredstate module.
Desiredstate now has zero engine dependencies.
Closes casehubio/casehub-desiredstate#1420-related"
```

In engine:
```bash
git add desiredstate-adapter/ pom.xml
git commit -m "refactor(#1420): add desiredstate-adapter — moved from desiredstate repo

CaseTransitionExecutor and dispatch registrations now live in engine.
Optional bridge module for apps running engine + desiredstate.
Refs #1420"
```

---

## Batch 3: Update engine goal-adapter deps + verify full chain [cycle fully broken]

### Task 3: Narrow engine goal-adapter dependency to goal-api

**Files:**
- Modify: `engine/goal-adapter/pom.xml`

**Interfaces:**
- Consumes: `casehub-desiredstate-goal-api` (from Batch 1)

- [ ] **Step 1: Update goal-adapter pom.xml**

Replace `casehub-desiredstate-goal-core` with `casehub-desiredstate-goal-api`:

```xml
<dependency>
    <groupId>io.casehub</groupId>
    <artifactId>casehub-desiredstate-goal-api</artifactId>
    <version>${version.io.casehub}</version>
</dependency>
```

Keep `casehub-desiredstate-goal-resolver` as-is (EngineGoalPlanner uses BackwardChainingGoalPlanner as fallback).

Add goal-core as test-scope if tests use `InMemoryGoalRegistry`:

```xml
<dependency>
    <groupId>io.casehub</groupId>
    <artifactId>casehub-desiredstate-goal-core</artifactId>
    <version>${version.io.casehub}</version>
    <scope>test</scope>
</dependency>
```

- [ ] **Step 2: Build and test engine goal-adapter**

Run: `./mvn test -pl goal-adapter`
Expected: All tests pass (EngineGoalPlannerTest, EngineGoalPlannerCdiTest).

- [ ] **Step 3: Full engine build**

Run: `./mvn clean install -q`
Expected: BUILD SUCCESS — all engine modules compile.

- [ ] **Step 4: Verify build order — clean workspace build**

The acid test: build desiredstate from scratch, then engine from scratch.

```bash
# Clean the slot .m2 of desiredstate and engine artifacts
find .m2/repository/io/casehub -name "casehub-desiredstate*" -type d -exec rm -rf {} + 2>/dev/null
find .m2/repository/io/casehub -name "casehub-engine*" -type d -exec rm -rf {} + 2>/dev/null

# Build in order
cd desiredstate && ./mvn install -DskipTests -q && cd ..
cd engine && ./mvn install -DskipTests -q && cd ..
```

Expected: Both build successfully. Desiredstate resolves zero engine artifacts. Engine resolves desiredstate artifacts from the first build.

- [ ] **Step 5: Update CLAUDE.md module tables**

In desiredstate CLAUDE.md: remove `engine-adapter` row from module table, add `goal/api` row.

In engine CLAUDE.md: add `desiredstate-adapter` row to module table, update `goal-adapter` dependency description.

- [ ] **Step 6: Commit**

In engine:
```bash
git add goal-adapter/pom.xml pom.xml CLAUDE.md
git commit -m "refactor(#1420): goal-adapter depends on goal-api instead of goal-core

Narrows engine's dependency surface on desiredstate. goal-api contains
only SPI types; implementation stays in goal-core.
Closes #1420"
```

In desiredstate:
```bash
git add CLAUDE.md
git commit -m "docs: update module table — goal/api added, engine-adapter removed Refs casehubio/engine#1420"
```

---

## References

- [2026-12-02-dep-cycle-resolution-design.md](2026-12-02-dep-cycle-resolution-design.md) — design spec
- `desiredstate/engine-adapter/pom.xml` — source of moved module
- `desiredstate/goal/core/pom.xml` — source of extracted types
- `engine/goal-adapter/pom.xml` — dependency to narrow
- [engine#1420](https://github.com/casehubio/engine/issues/1420) — issue
