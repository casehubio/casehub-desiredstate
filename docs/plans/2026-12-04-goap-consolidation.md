# GOAP+ Consolidation Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use
> subagent-driven-development (recommended) or executing-plans to
> implement this plan task-by-task. Each task follows TDD
> (test-driven-development) and uses ide-tooling for structural
> editing. Steps use checkbox (`- [ ]`) syntax for tracking.

**Focal issue:** casehubio/casehub-desiredstate#249 — Unified goal/playbook model
**Issue group:** follow-up to casehubio/engine#1420

**Goal:** Move the GOAP+ planner from engine to desiredstate, making engine a
downstream consumer of desiredstate's goal system.

**Architecture:** Create `goal/planner-goap` module in desiredstate with 6 core
GOAP classes + `GoapGoalPlanner` (renamed from `EngineGoalPlanner`). Extract
`openWorld(JsonNode)` to an engine-local factory before the move. After the move,
engine's planning module imports GOAP types from desiredstate instead of engine-api.
Spring auto-config module ensures classpath activation works in both frameworks.

**Tech Stack:** Java 21, Maven, Quarkus CDI (`@ApplicationScoped`, `@DefaultBean`),
Spring Boot (`@AutoConfiguration`, `@ConditionalOnMissingBean`)

## Global Constraints

- Version: `0.4-SNAPSHOT` (matches parent)
- Group: `io.casehub`
- New package: `io.casehub.desiredstate.goal.planner.goap`
- License header: Apache 2.0 (copy from existing GOAP files)
- Test naming: `*Test.java` (never `*IT.java` — surefire, not failsafe)
- Build: `./mvn clean install` from desiredstate root; `./mvn clean install` from engine root
- Both repos must build independently after all tasks complete

---

## Batch 1: Pre-move preparation in engine

### Task 1: Extract `openWorld(JsonNode)` to engine-local factory

**Files:**
- Create: `engine/planning-core/src/main/java/io/casehub/engine/planning/goap/GoapWorldStateFactory.java`
- Create: `engine/planning-core/src/test/java/io/casehub/engine/planning/goap/GoapWorldStateFactoryTest.java`
- Modify: `engine/api/src/main/java/io/casehub/engine/plan/goap/GoapWorldState.java:56-72` (remove `openWorld`)
- Modify: `engine/planning-core/src/main/java/io/casehub/engine/planning/adaptation/GoapRepairStrategy.java:101`
- Modify: `engine/planning-core/src/main/java/io/casehub/engine/planning/decomposition/GoapDecompositionStrategy.java:155`
- Modify: `engine/runtime-core/src/main/java/io/casehub/engine/runtime/engine/handler/ExpectationValidator.java:53`
- Test: `engine/planning-core/src/test/java/io/casehub/engine/planning/goap/GoapWorldStateFactoryTest.java`

**Interfaces:**
- Produces: `GoapWorldStateFactory.fromJsonNode(JsonNode) → GoapWorldState` (static factory)
- Consumes: `GoapWorldState.closedWorld(Map)`, `GoapWorldState.with(String, Condition)`, `Condition.fromBoolean(boolean)`

- [ ] **Step 1: Write failing test for GoapWorldStateFactory**

```java
package io.casehub.engine.planning.goap;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.casehub.engine.plan.goap.Condition;
import io.casehub.engine.plan.goap.GoapWorldState;
import org.junit.jupiter.api.Test;

class GoapWorldStateFactoryTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Test
    void fromJsonNode_booleanFields() throws Exception {
        JsonNode node = MAPPER.readTree("{\"ready\": true, \"blocked\": false}");
        GoapWorldState state = GoapWorldStateFactory.fromJsonNode(node);
        assertThat(state.get("ready")).isEqualTo(Condition.TRUE);
        assertThat(state.get("blocked")).isEqualTo(Condition.FALSE);
    }

    @Test
    void fromJsonNode_nonBooleanFieldsTreatedAsTrue() throws Exception {
        JsonNode node = MAPPER.readTree("{\"name\": \"alice\", \"count\": 42}");
        GoapWorldState state = GoapWorldStateFactory.fromJsonNode(node);
        assertThat(state.get("name")).isEqualTo(Condition.TRUE);
        assertThat(state.get("count")).isEqualTo(Condition.TRUE);
    }

    @Test
    void fromJsonNode_nullFieldsSkipped() throws Exception {
        JsonNode node = MAPPER.readTree("{\"present\": true, \"absent\": null}");
        GoapWorldState state = GoapWorldStateFactory.fromJsonNode(node);
        assertThat(state.get("present")).isEqualTo(Condition.TRUE);
        assertThat(state.get("absent")).isEqualTo(Condition.UNKNOWN);
    }

    @Test
    void fromJsonNode_emptyObject() throws Exception {
        JsonNode node = MAPPER.readTree("{}");
        GoapWorldState state = GoapWorldStateFactory.fromJsonNode(node);
        assertThat(state.conditions()).isEmpty();
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `./mvn test -pl planning-core -Dtest=GoapWorldStateFactoryTest -f /Users/mdproctor/claude/casehub/slots/234/engine/pom.xml`
Expected: FAIL — `GoapWorldStateFactory` does not exist

- [ ] **Step 3: Implement GoapWorldStateFactory**

```java
package io.casehub.engine.planning.goap;

import com.fasterxml.jackson.databind.JsonNode;
import io.casehub.engine.plan.goap.Condition;
import io.casehub.engine.plan.goap.GoapWorldState;
import java.util.HashMap;
import java.util.Map;

public final class GoapWorldStateFactory {

    private GoapWorldStateFactory() {}

    public static GoapWorldState fromJsonNode(JsonNode workingLayer) {
        Map<String, Condition> conditions = new HashMap<>();
        workingLayer.fieldNames().forEachRemaining(key -> {
            JsonNode value = workingLayer.get(key);
            if (value.isNull()) {
                return;
            } else if (value.isBoolean()) {
                conditions.put(key, Condition.fromBoolean(value.booleanValue()));
            } else {
                conditions.put(key, Condition.TRUE);
            }
        });
        return new GoapWorldState(conditions);
    }
}
```

- [ ] **Step 4: Run test to verify it passes**

Run: `./mvn test -pl planning-core -Dtest=GoapWorldStateFactoryTest -f /Users/mdproctor/claude/casehub/slots/234/engine/pom.xml`
Expected: PASS

- [ ] **Step 5: Update 3 callers to use GoapWorldStateFactory**

In `GoapRepairStrategy.java:101` change:
```java
// Before:
GoapWorldState worldState = GoapWorldState.openWorld(context);
// After:
GoapWorldState worldState = GoapWorldStateFactory.fromJsonNode(context);
```
Add import: `import io.casehub.engine.planning.goap.GoapWorldStateFactory;`

In `GoapDecompositionStrategy.java:155` change:
```java
// Before:
GoapWorldState worldState = GoapWorldState.openWorld(state);
// After:
GoapWorldState worldState = GoapWorldStateFactory.fromJsonNode(state);
```
Add import: `import io.casehub.engine.planning.goap.GoapWorldStateFactory;`

In `ExpectationValidator.java:53` change:
```java
// Before:
GoapWorldState worldState = GoapWorldState.openWorld(workingLayer);
// After:
GoapWorldState worldState = GoapWorldStateFactory.fromJsonNode(workingLayer);
```
Add import: `import io.casehub.engine.planning.goap.GoapWorldStateFactory;`

- [ ] **Step 6: Remove `openWorld(JsonNode)` from GoapWorldState**

Delete lines 56-72 from `GoapWorldState.java` — the `openWorld` method and its
`com.fasterxml.jackson.databind` imports.

- [ ] **Step 7: Run full engine test suite**

Run: `TESTCONTAINERS_RYUK_DISABLED=true ./mvn clean test -f /Users/mdproctor/claude/casehub/slots/234/engine/pom.xml`
Expected: All tests pass — no remaining callers of `openWorld`

- [ ] **Step 8: Commit**

```bash
git -C /Users/mdproctor/claude/casehub/slots/234/engine add planning-core/src/main/java/io/casehub/engine/planning/goap/GoapWorldStateFactory.java planning-core/src/test/java/io/casehub/engine/planning/goap/GoapWorldStateFactoryTest.java api/src/main/java/io/casehub/engine/plan/goap/GoapWorldState.java planning-core/src/main/java/io/casehub/engine/planning/adaptation/GoapRepairStrategy.java planning-core/src/main/java/io/casehub/engine/planning/decomposition/GoapDecompositionStrategy.java runtime-core/src/main/java/io/casehub/engine/runtime/engine/handler/ExpectationValidator.java
git -C /Users/mdproctor/claude/casehub/slots/234/engine commit -m "refactor: extract openWorld(JsonNode) to engine-local GoapWorldStateFactory Refs casehubio/casehub-desiredstate#249"
```

---

## Batch 2: Create desiredstate module and move code

### Task 2: Create `goal/planner-goap` module with pom.xml

**Files:**
- Create: `goal/planner-goap/pom.xml`
- Modify: `goal/pom.xml` (add `<module>planner-goap</module>`)

**Interfaces:**
- Produces: Maven module `casehub-desiredstate-goal-planner-goap`

- [ ] **Step 1: Create module pom.xml**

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

    <artifactId>casehub-desiredstate-goal-planner-goap</artifactId>
    <name>CaseHub Desired State :: Goal :: Planner GOAP</name>
    <description>GOAP A* planner implementation of GoalPlanner.
        Classpath-activated — displaces BackwardChainingGoalPlanner when present.
        Includes backward pruning, forward simulation, ternary world state,
        cost/benefit optimization.</description>

    <dependencies>
        <dependency>
            <groupId>io.casehub</groupId>
            <artifactId>casehub-desiredstate-goal-api</artifactId>
        </dependency>
        <dependency>
            <groupId>io.casehub</groupId>
            <artifactId>casehub-desiredstate-goal-resolver</artifactId>
        </dependency>
        <dependency>
            <groupId>io.quarkus</groupId>
            <artifactId>quarkus-arc</artifactId>
            <scope>provided</scope>
        </dependency>

        <dependency>
            <groupId>io.casehub</groupId>
            <artifactId>casehub-desiredstate-goal-core</artifactId>
            <scope>test</scope>
        </dependency>
        <dependency>
            <groupId>org.junit.jupiter</groupId>
            <artifactId>junit-jupiter-api</artifactId>
            <scope>test</scope>
        </dependency>
        <dependency>
            <groupId>org.assertj</groupId>
            <artifactId>assertj-core</artifactId>
            <scope>test</scope>
        </dependency>
    </dependencies>
</project>
```

- [ ] **Step 2: Add module to goal parent pom**

In `goal/pom.xml`, add `<module>planner-goap</module>` after `<module>probe</module>`:

```xml
<modules>
    <module>api</module>
    <module>core</module>
    <module>resolver</module>
    <module>yaml</module>
    <module>annotations</module>
    <module>adapter-ds</module>
    <module>adapter-playbook</module>
    <module>runtime</module>
    <module>runtime-spring</module>
    <module>probe</module>
    <module>planner-goap</module>
</modules>
```

- [ ] **Step 3: Create source directory structure**

```bash
mkdir -p /Users/mdproctor/claude/casehub/slots/234/desiredstate/goal/planner-goap/src/main/java/io/casehub/desiredstate/goal/planner/goap
mkdir -p /Users/mdproctor/claude/casehub/slots/234/desiredstate/goal/planner-goap/src/test/java/io/casehub/desiredstate/goal/planner/goap
```

- [ ] **Step 4: Verify module compiles**

Run: `./mvn compile -pl goal/planner-goap -f /Users/mdproctor/claude/casehub/slots/234/desiredstate/pom.xml`
Expected: BUILD SUCCESS (empty module)

- [ ] **Step 5: Commit**

```bash
git -C /Users/mdproctor/claude/casehub/slots/234/desiredstate add goal/planner-goap/pom.xml goal/pom.xml
git -C /Users/mdproctor/claude/casehub/slots/234/desiredstate commit -m "feat: create goal-planner-goap module scaffold Refs casehubio/casehub-desiredstate#249"
```

### Task 3: Move 6 GOAP core classes to desiredstate

**Files:**
- Create: `goal/planner-goap/src/main/java/io/casehub/desiredstate/goal/planner/goap/Condition.java`
- Create: `goal/planner-goap/src/main/java/io/casehub/desiredstate/goal/planner/goap/CostFunction.java`
- Create: `goal/planner-goap/src/main/java/io/casehub/desiredstate/goal/planner/goap/GoapWorldState.java`
- Create: `goal/planner-goap/src/main/java/io/casehub/desiredstate/goal/planner/goap/GoapAction.java`
- Create: `goal/planner-goap/src/main/java/io/casehub/desiredstate/goal/planner/goap/PlannerConfig.java`
- Create: `goal/planner-goap/src/main/java/io/casehub/desiredstate/goal/planner/goap/GoapPlanner.java`
- Test: existing engine tests confirm current behaviour

**Interfaces:**
- Produces: All 6 classes with package `io.casehub.desiredstate.goal.planner.goap`, identical API to engine versions minus `openWorld(JsonNode)`

- [ ] **Step 1: Copy and repackage Condition**

Copy `engine/api/src/main/java/io/casehub/engine/plan/goap/Condition.java` to
`goal/planner-goap/src/main/java/io/casehub/desiredstate/goal/planner/goap/Condition.java`.
Change package to `io.casehub.desiredstate.goal.planner.goap`.

```java
package io.casehub.desiredstate.goal.planner.goap;

public enum Condition {
  TRUE,
  FALSE,
  UNKNOWN;

  public static Condition fromBoolean(boolean value) {
    return value ? TRUE : FALSE;
  }
}
```

- [ ] **Step 2: Copy and repackage CostFunction**

```java
package io.casehub.desiredstate.goal.planner.goap;

@FunctionalInterface
public interface CostFunction {
  double compute(GoapWorldState currentState);
}
```

- [ ] **Step 3: Copy and repackage GoapWorldState (without openWorld)**

Copy from engine, change package, remove `openWorld(JsonNode)` method and its Jackson import.
Keep `closedWorld`, `with`, `get`, `satisfies`, `satisfiesAll`, and the record constructor.

```java
package io.casehub.desiredstate.goal.planner.goap;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

public record GoapWorldState(Map<String, Condition> conditions) {

  public GoapWorldState {
    conditions = Map.copyOf(conditions);
  }

  public GoapWorldState with(String key, Condition value) {
    Map<String, Condition> copy = new HashMap<>(conditions);
    copy.put(key, value);
    return new GoapWorldState(copy);
  }

  public GoapWorldState with(String key, boolean value) {
    return with(key, Condition.fromBoolean(value));
  }

  public Condition get(String key) {
    return conditions.getOrDefault(key, Condition.UNKNOWN);
  }

  public boolean satisfies(String goalCondition) {
    return get(goalCondition) == Condition.TRUE;
  }

  public boolean satisfiesAll(Set<String> goalConditions) {
    return goalConditions.stream().allMatch(this::satisfies);
  }

  public static GoapWorldState closedWorld(Map<String, Boolean> known) {
    Map<String, Condition> conditions = new HashMap<>();
    known.forEach((k, v) -> conditions.put(k, Condition.fromBoolean(v)));
    return new GoapWorldState(conditions);
  }
}
```

- [ ] **Step 4: Copy and repackage GoapAction, PlannerConfig, GoapPlanner**

Copy each from engine, change package to `io.casehub.desiredstate.goal.planner.goap`.
No other changes needed — these classes have zero engine-specific imports.

- [ ] **Step 5: Verify desiredstate compiles**

Run: `./mvn compile -pl goal/planner-goap -f /Users/mdproctor/claude/casehub/slots/234/desiredstate/pom.xml`
Expected: BUILD SUCCESS

- [ ] **Step 6: Commit**

```bash
git -C /Users/mdproctor/claude/casehub/slots/234/desiredstate add goal/planner-goap/src/main/
git -C /Users/mdproctor/claude/casehub/slots/234/desiredstate commit -m "feat: add GOAP+ planner core classes to desiredstate Refs casehubio/casehub-desiredstate#249"
```

### Task 4: Move GoapGoalPlanner and portable tests

**Files:**
- Create: `goal/planner-goap/src/main/java/io/casehub/desiredstate/goal/planner/goap/GoapGoalPlanner.java`
- Create: `goal/planner-goap/src/test/java/io/casehub/desiredstate/goal/planner/goap/GoapPlannerTest.java`
- Create: `goal/planner-goap/src/test/java/io/casehub/desiredstate/goal/planner/goap/GoapActionTest.java`
- Create: `goal/planner-goap/src/test/java/io/casehub/desiredstate/goal/planner/goap/GoapWorldStateTest.java`
- Create: `goal/planner-goap/src/test/java/io/casehub/desiredstate/goal/planner/goap/ConditionTest.java`
- Create: `goal/planner-goap/src/test/java/io/casehub/desiredstate/goal/planner/goap/PlannerConfigTest.java`
- Create: `goal/planner-goap/src/test/java/io/casehub/desiredstate/goal/planner/goap/GoapGoalPlannerTest.java`

**Interfaces:**
- Produces: `GoapGoalPlanner implements GoalPlanner` — `@ApplicationScoped`, displaces `@DefaultBean` producer
- Consumes: `GoalPlanner`, `GoalRegistry`, `GoalStateEvaluator`, `GoalDefinition`, `ResolvedGoalGraph`, `BackwardChainingGoalPlanner` (all from desiredstate)

- [ ] **Step 1: Create GoapGoalPlanner**

Copy `EngineGoalPlanner.java` from engine. Rename class to `GoapGoalPlanner`.
Change package to `io.casehub.desiredstate.goal.planner.goap`.
Update all GOAP imports from `io.casehub.engine.plan.goap` to `io.casehub.desiredstate.goal.planner.goap`.
Remove `io.casehub.engine` imports — all types are now desiredstate-local.

```java
package io.casehub.desiredstate.goal.planner.goap;

import io.casehub.desiredstate.goal.GoalDefinition;
import io.casehub.desiredstate.goal.GoalPlanner;
import io.casehub.desiredstate.goal.GoalPlanningException;
import io.casehub.desiredstate.goal.GoalRegistry;
import io.casehub.desiredstate.goal.GoalRequirement;
import io.casehub.desiredstate.goal.GoalStateEvaluator;
import io.casehub.desiredstate.goal.ResolvedGoal;
import io.casehub.desiredstate.goal.ResolvedGoalGraph;
import io.casehub.desiredstate.goal.resolver.BackwardChainingGoalPlanner;
import jakarta.enterprise.context.ApplicationScoped;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

@ApplicationScoped
public class GoapGoalPlanner implements GoalPlanner {

  private final BackwardChainingGoalPlanner fallback = new BackwardChainingGoalPlanner();

  @Override
  public ResolvedGoalGraph plan(
      String targetGoal, GoalRegistry registry, GoalStateEvaluator state) {
    GoalDefinition target =
        registry
            .resolve(targetGoal)
            .orElseThrow(
                () -> new GoalPlanningException(targetGoal, "Unknown goal: " + targetGoal));

    if (!hasGoapAnnotations(target, registry)) {
      return fallback.plan(targetGoal, registry, state);
    }

    List<GoalDefinition> allGoals = collectTransitiveDependencies(targetGoal, registry);
    List<GoalDefinition> goapGoals =
        allGoals.stream().filter(GoapGoalPlanner::hasGoapMetadata).toList();
    List<GoalDefinition> simpleGoals = allGoals.stream().filter(g -> !hasGoapMetadata(g)).toList();

    Map<String, Boolean> initialConditions = new HashMap<>();
    for (GoalDefinition goal : allGoals) {
      initialConditions.put(goal.name(), state.isSatisfied(goal));
    }
    GoapWorldState initial = GoapWorldState.closedWorld(initialConditions);

    Set<String> goalConditions = Set.of(targetGoal);

    List<GoapAction> actions = goapGoals.stream().map(GoapGoalPlanner::toGoapAction).toList();

    GoapPlanner goapPlanner = new GoapPlanner();
    List<GoapAction> plan =
        goapPlanner.plan(initial, goalConditions, actions, PlannerConfig.defaults());

    List<ResolvedGoal> resolved = new ArrayList<>();
    Map<String, Set<String>> dependencies = new HashMap<>();

    for (GoalDefinition simple : simpleGoals) {
      resolved.add(new ResolvedGoal(simple, state.isSatisfied(simple)));
    }

    String previousGoal = null;
    for (GoapAction action : plan) {
      GoalDefinition goal = registry.resolve(action.name()).orElse(null);
      if (goal != null) {
        resolved.add(new ResolvedGoal(goal, false));
        if (previousGoal != null) {
          dependencies.computeIfAbsent(action.name(), k -> new HashSet<>()).add(previousGoal);
        }
        previousGoal = action.name();
      }
    }

    GoalDefinition targetDef = registry.resolve(targetGoal).orElseThrow();
    if (resolved.stream().noneMatch(g -> g.name().equals(targetGoal))) {
      resolved.add(new ResolvedGoal(targetDef, state.isSatisfied(targetDef)));
    }

    return new ResolvedGoalGraph(resolved, dependencies);
  }

  private boolean hasGoapAnnotations(GoalDefinition goal, GoalRegistry registry) {
    if (hasGoapMetadata(goal)) return true;
    for (GoalRequirement req : goal.requires()) {
      if (req instanceof GoalRequirement.Named named) {
        GoalDefinition dep = registry.resolve(named.goalName()).orElse(null);
        if (dep != null && hasGoapMetadata(dep)) return true;
      }
    }
    return false;
  }

  static boolean hasGoapMetadata(GoalDefinition goal) {
    Map<String, Object> meta = goal.metadata();
    return meta.containsKey("effect")
        || meta.containsKey("cost")
        || meta.containsKey("benefit")
        || meta.containsKey("precondition");
  }

  static GoapAction toGoapAction(GoalDefinition goal) {
    Map<String, Object> meta = goal.metadata();

    @SuppressWarnings("unchecked")
    Map<String, Boolean> effects =
        meta.containsKey("effect")
            ? (Map<String, Boolean>) meta.get("effect")
            : Map.of(goal.name(), true);

    Map<String, Boolean> preconditions = new HashMap<>();
    for (GoalRequirement req : goal.requires()) {
      if (req instanceof GoalRequirement.Named named) {
        preconditions.put(named.goalName(), true);
      }
    }
    if (meta.containsKey("precondition")) {
      @SuppressWarnings("unchecked")
      Map<String, Boolean> annotationPreconditions =
          (Map<String, Boolean>) meta.get("precondition");
      preconditions.putAll(annotationPreconditions);
    }

    double cost = meta.containsKey("cost") ? ((Number) meta.get("cost")).doubleValue() : 1.0;
    double benefit =
        meta.containsKey("benefit") ? ((Number) meta.get("benefit")).doubleValue() : 0.0;

    return new GoapAction(goal.name(), preconditions, effects, cost, benefit, Map.of(), null);
  }

  private List<GoalDefinition> collectTransitiveDependencies(
      String goalName, GoalRegistry registry) {
    List<GoalDefinition> result = new ArrayList<>();
    Set<String> visited = new LinkedHashSet<>();
    collectDeps(goalName, registry, visited, result);
    return result;
  }

  private void collectDeps(
      String goalName, GoalRegistry registry, Set<String> visited, List<GoalDefinition> result) {
    if (visited.contains(goalName)) return;
    visited.add(goalName);
    GoalDefinition goal =
        registry
            .resolve(goalName)
            .orElseThrow(() -> new GoalPlanningException(goalName, "Unknown goal: " + goalName));
    for (GoalRequirement req : goal.requires()) {
      if (req instanceof GoalRequirement.Named named) {
        collectDeps(named.goalName(), registry, visited, result);
      }
    }
    result.add(goal);
  }
}
```

- [ ] **Step 2: Copy and repackage 5 pure planner tests**

Copy from `engine/api/src/test/java/io/casehub/engine/plan/goap/`:
- `GoapPlannerTest.java`
- `GoapActionTest.java`
- `GoapWorldStateTest.java`
- `ConditionTest.java`
- `PlannerConfigTest.java`

Change package in each to `io.casehub.desiredstate.goal.planner.goap`.
Update all GOAP imports from `io.casehub.engine.plan.goap` to
`io.casehub.desiredstate.goal.planner.goap`.

- [ ] **Step 3: Copy and repackage GoapGoalPlannerTest**

Copy `engine/goal-adapter/src/test/java/io/casehub/engine/goal/EngineGoalPlannerTest.java`.
Rename to `GoapGoalPlannerTest.java`. Change package. Update imports — all desiredstate
types stay, engine GOAP imports change to `io.casehub.desiredstate.goal.planner.goap`.
Rename class references from `EngineGoalPlanner` to `GoapGoalPlanner`.

- [ ] **Step 4: Run all tests in planner-goap module**

Run: `./mvn test -pl goal/planner-goap -f /Users/mdproctor/claude/casehub/slots/234/desiredstate/pom.xml`
Expected: All 7 test classes pass (5 pure planner + GoapGoalPlannerTest + at least 1 test each)

- [ ] **Step 5: Run full desiredstate build**

Run: `./mvn clean install -f /Users/mdproctor/claude/casehub/slots/234/desiredstate/pom.xml`
Expected: BUILD SUCCESS — all existing modules still pass, new module passes

- [ ] **Step 6: Commit**

```bash
git -C /Users/mdproctor/claude/casehub/slots/234/desiredstate add goal/planner-goap/src/
git -C /Users/mdproctor/claude/casehub/slots/234/desiredstate commit -m "feat: add GoapGoalPlanner and portable tests to desiredstate Refs casehubio/casehub-desiredstate#249"
```

---

## Batch 3: Engine cleanup

### Task 5: Remove engine GOAP package, goal-adapter module, and update imports

`CaseDefinition.goapActions` in engine-api uses `List<GoapAction>` directly (84
references across engine). Since `GoapAction` moves to desiredstate, engine-api gains
a compile dependency on `casehub-desiredstate-goal-planner-goap`. This is the correct
direction (engine → desiredstate) and creates no cycle.

**Files:**
- Delete: `engine/api/src/main/java/io/casehub/engine/plan/goap/` (6 files)
- Delete: `engine/api/src/test/java/io/casehub/engine/plan/goap/` (5 test files)
- Delete: `engine/goal-adapter/` (entire module)
- Modify: `engine/pom.xml` (remove `<module>goal-adapter</module>`)
- Modify: `engine/api/pom.xml` (add `casehub-desiredstate-goal-planner-goap` dep)
- Modify: `engine/planning-core/pom.xml` (add `casehub-desiredstate-goal-planner-goap` dep)
- Modify: All source files importing from `io.casehub.engine.plan.goap` (update to `io.casehub.desiredstate.goal.planner.goap`)

**Interfaces:**
- Consumes: All 6 GOAP types from `io.casehub.desiredstate.goal.planner.goap` (desiredstate module)

- [ ] **Step 1: Add desiredstate GOAP dependency to engine-api and planning-core poms**

Add to `engine/api/pom.xml` dependencies (for `CaseDefinition.goapActions`,
`YamlCaseDefinitionConverter`, `CaseDefinitionRecorder`, `ExpectedEffectResolver`):

```xml
<dependency>
    <groupId>io.casehub</groupId>
    <artifactId>casehub-desiredstate-goal-planner-goap</artifactId>
    <version>${project.version}</version>
</dependency>
```

Add to `engine/planning-core/pom.xml` dependencies (for `GoapDecompositionStrategy`,
`GoapPlanningStrategy`, `AdaptivePlanningStrategy`, `GoapCostEnricher`,
`GoapRepairStrategy`, `GoapWorldStateFactory`):

```xml
<dependency>
    <groupId>io.casehub</groupId>
    <artifactId>casehub-desiredstate-goal-planner-goap</artifactId>
    <version>${project.version}</version>
</dependency>
```

- [ ] **Step 2: Update all engine source file imports**

In every file that imports from `io.casehub.engine.plan.goap`, change to
`io.casehub.desiredstate.goal.planner.goap`. Key files:

**engine-api module:**
- `CaseDefinition.java` — 7 fully-qualified references to `io.casehub.engine.plan.goap.GoapAction` → `io.casehub.desiredstate.goal.planner.goap.GoapAction`
- `YamlCaseDefinitionConverter.java` — `GoapAction` import + 10 usages
- `ExpectedEffectResolver.java` (in common-core) — `GoapAction` import

**annotations module:**
- `CaseDefinitionRecorder.java` — `GoapAction` import + 3 usages

**planning-core module:**
- `GoapWorldStateFactory.java` — `GoapWorldState`, `Condition`
- `GoapRepairStrategy.java` — `GoapAction`, `GoapPlanner`, `GoapWorldState`, `PlannerConfig`
- `GoapDecompositionStrategy.java` — `GoapAction`, `GoapPlanner`, `GoapWorldState`, `PlannerConfig`
- `GoapPlanningStrategy.java` — `GoapAction`, `GoapPlanner`, `GoapWorldState`, `Condition`, `PlannerConfig`
- `AdaptivePlanningStrategy.java` — `GoapAction` import
- `GoapCostEnricher.java` — `GoapAction` import

**runtime-core module:**
- `ExpectationValidator.java` — `GoapWorldState`, `Condition`

Bulk find-and-replace across all `.java` files:
`io.casehub.engine.plan.goap` → `io.casehub.desiredstate.goal.planner.goap`

- [ ] **Step 3: Update engine test imports**

Same import change in all engine-bound test files. Add test-scope dependency to
`engine/planning/pom.xml`:

```xml
<dependency>
    <groupId>io.casehub</groupId>
    <artifactId>casehub-desiredstate-goal-planner-goap</artifactId>
    <version>${project.version}</version>
    <scope>test</scope>
</dependency>
```

Also check `engine/api/src/test/` for GOAP-referencing tests:
- `CaseDefinitionYamlMapperGoapTest.java`
- `GoalExpressionDeserializerTest.java` (may reference `GoapAction`)

Update imports in all test files from `io.casehub.engine.plan.goap` to
`io.casehub.desiredstate.goal.planner.goap`.

- [ ] **Step 4: Add dependency to engine common-core pom**

`ExpectedEffectResolver` is in `common-core/`. Add to `engine/common-core/pom.xml`:

```xml
<dependency>
    <groupId>io.casehub</groupId>
    <artifactId>casehub-desiredstate-goal-planner-goap</artifactId>
    <version>${project.version}</version>
</dependency>
```

- [ ] **Step 5: Remove goal-adapter module**

Remove `<module>goal-adapter</module>` from `engine/pom.xml`.
Delete the entire `engine/goal-adapter/` directory.

- [ ] **Step 6: Remove engine GOAP source and test packages**

Delete `engine/api/src/main/java/io/casehub/engine/plan/goap/` (6 source files).
Delete `engine/api/src/test/java/io/casehub/engine/plan/goap/` (5 test files).

- [ ] **Step 7: Run full engine test suite**

Run: `TESTCONTAINERS_RYUK_DISABLED=true ./mvn clean test -f /Users/mdproctor/claude/casehub/slots/234/engine/pom.xml`
Expected: All tests pass. No compilation errors — all GOAP types now imported from desiredstate.

- [ ] **Step 8: Commit**

```bash
git -C /Users/mdproctor/claude/casehub/slots/234/engine add -A
git -C /Users/mdproctor/claude/casehub/slots/234/engine commit -m "refactor: remove engine GOAP package and goal-adapter — consolidated into desiredstate Refs casehubio/casehub-desiredstate#249"
```

---

## Batch 4: Spring auto-configuration

### Task 6: Create `goal/planner-goap-spring` module

**Files:**
- Create: `goal/planner-goap-spring/pom.xml`
- Create: `goal/planner-goap-spring/src/main/java/io/casehub/desiredstate/goal/planner/goap/spring/GoapGoalPlannerAutoConfiguration.java`
- Create: `goal/planner-goap-spring/src/main/resources/META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports`
- Modify: `goal/pom.xml` (add `<module>planner-goap-spring</module>`)

**Interfaces:**
- Produces: Spring `@AutoConfiguration` that registers `GoapGoalPlanner` bean, displacing `GoalAutoConfiguration`'s `@ConditionalOnMissingBean`

- [ ] **Step 1: Create module pom.xml**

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

    <artifactId>casehub-desiredstate-goal-planner-goap-spring</artifactId>
    <name>CaseHub Desired State :: Goal :: Planner GOAP :: Spring</name>
    <description>Spring AutoConfiguration for GoapGoalPlanner.
        Classpath-activated — registers GoapGoalPlanner bean before
        GoalAutoConfiguration's ConditionalOnMissingBean check.</description>

    <dependencies>
        <dependency>
            <groupId>io.casehub</groupId>
            <artifactId>casehub-desiredstate-goal-planner-goap</artifactId>
        </dependency>
        <dependency>
            <groupId>io.casehub</groupId>
            <artifactId>casehub-desiredstate-goal-api</artifactId>
        </dependency>
        <dependency>
            <groupId>org.springframework.boot</groupId>
            <artifactId>spring-boot-autoconfigure</artifactId>
            <scope>provided</scope>
        </dependency>
    </dependencies>
</project>
```

- [ ] **Step 2: Create auto-configuration class**

```java
package io.casehub.desiredstate.goal.planner.goap.spring;

import io.casehub.desiredstate.goal.GoalPlanner;
import io.casehub.desiredstate.goal.planner.goap.GoapGoalPlanner;
import io.casehub.desiredstate.goal.spring.GoalAutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigureBefore;
import org.springframework.context.annotation.Bean;

@AutoConfiguration
@AutoConfigureBefore(GoalAutoConfiguration.class)
public class GoapGoalPlannerAutoConfiguration {

    @Bean
    public GoalPlanner goalPlanner() {
        return new GoapGoalPlanner();
    }
}
```

- [ ] **Step 3: Create auto-configuration imports file**

Create `goal/planner-goap-spring/src/main/resources/META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports`:

```
io.casehub.desiredstate.goal.planner.goap.spring.GoapGoalPlannerAutoConfiguration
```

- [ ] **Step 4: Add module to goal parent pom**

In `goal/pom.xml`, add `<module>planner-goap-spring</module>` after `<module>planner-goap</module>`.

- [ ] **Step 5: Verify desiredstate full build**

Run: `./mvn clean install -f /Users/mdproctor/claude/casehub/slots/234/desiredstate/pom.xml`
Expected: BUILD SUCCESS

- [ ] **Step 6: Commit**

```bash
git -C /Users/mdproctor/claude/casehub/slots/234/desiredstate add goal/planner-goap-spring/ goal/pom.xml
git -C /Users/mdproctor/claude/casehub/slots/234/desiredstate commit -m "feat: add Spring AutoConfiguration for GoapGoalPlanner Refs casehubio/casehub-desiredstate#249"
```

---

## Batch 5: Cross-repo verification

### Task 7: Full cross-repo build verification

**Files:** (no changes — verification only)

- [ ] **Step 1: Clean build desiredstate**

Run: `./mvn clean install -f /Users/mdproctor/claude/casehub/slots/234/desiredstate/pom.xml`
Expected: BUILD SUCCESS — all modules including new `goal-planner-goap` and `goal-planner-goap-spring`

- [ ] **Step 2: Clean build engine**

Run: `TESTCONTAINERS_RYUK_DISABLED=true ./mvn clean test -f /Users/mdproctor/claude/casehub/slots/234/engine/pom.xml`
Expected: BUILD SUCCESS — all tests pass with GOAP types imported from desiredstate

- [ ] **Step 3: Verify dependency direction**

Confirm no engine dependency in desiredstate:

```bash
grep -r "casehub-engine" /Users/mdproctor/claude/casehub/slots/234/desiredstate/goal/planner-goap/pom.xml
```
Expected: no matches

Confirm desiredstate dependency in engine:

```bash
grep "casehub-desiredstate-goal-planner-goap" /Users/mdproctor/claude/casehub/slots/234/engine/planning-core/pom.xml
```
Expected: 1 match

- [ ] **Step 4: Verify no remaining engine GOAP references**

```bash
grep -rn "io.casehub.engine.plan.goap" /Users/mdproctor/claude/casehub/slots/234/engine/api/src /Users/mdproctor/claude/casehub/slots/234/engine/planning-core/src /Users/mdproctor/claude/casehub/slots/234/engine/planning/src /Users/mdproctor/claude/casehub/slots/234/engine/runtime-core/src 2>/dev/null
```
Expected: no matches — all imports updated to `io.casehub.desiredstate.goal.planner.goap`

- [ ] **Step 5: Commit verification results (if any fixes needed)**

If any fixes were required, commit them. Otherwise, this task is verification-only.

## References

- [2026-12-04-goap-consolidation-design.md] — design spec this plan implements
- [engine/api/src/main/java/io/casehub/engine/plan/goap/] — 6 source files being moved
- [engine/goal-adapter/src/main/java/io/casehub/engine/goal/EngineGoalPlanner.java] — planner being moved and renamed
- [desiredstate/goal/api/src/main/java/io/casehub/desiredstate/goal/GoalPlanner.java:3] — SPI interface
- [desiredstate/goal/runtime/src/main/java/io/casehub/desiredstate/goal/runtime/GoalRuntimeBeans.java:36-38] — `@DefaultBean` producer displaced by `GoapGoalPlanner`
- [desiredstate/goal/runtime-spring/src/main/java/io/casehub/desiredstate/goal/spring/GoalAutoConfiguration.java:30-33] — `@ConditionalOnMissingBean` displaced by Spring auto-config
- [casehubio/casehub-desiredstate#249] — parent issue
- [casehubio/engine#1420] — dependency cycle that motivated this consolidation
