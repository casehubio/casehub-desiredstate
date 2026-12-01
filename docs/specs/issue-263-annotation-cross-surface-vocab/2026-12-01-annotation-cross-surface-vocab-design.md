# #@ YAML Annotations: Cross-Surface Vocabulary with Classpath-Activated Engine Planning

**Date:** 2026-12-01
**Status:** Draft
**Scope:** Cross-project (platform, desiredstate, engine)
**Issue:** casehubio/casehub-desiredstate#263

## Motivation

Platform's `yaml-core` has a `#@` pre-parser annotation system (`AnnotationExtractor`, `AnnotationParser`,
`AnnotationMap`) that lets authors annotate YAML steps with inline metadata like `#@timeout(30s)`,
`#@retry(3)`, `#@inject(credentialResolver)`. Walker's step resolution pipeline automatically merges
12 migrated decorators (`timeout`, `retry`, `delay`, `priority`, `resource`, `background`, `on-error`,
`trigger`, `semaphore`, `at`, `cancel`, `mutex`) into `ResolvedStep.decorators()` and attaches all
annotations to `ResolvedStep.annotations()`.

The goal/playbook unification epic (#249) adopted Walker for plugin YAML step parsing (#255) and goal
achieve blocks. But neither `GoalYamlParser` nor `PluginParser` calls `AnnotationExtractor.extract()` —
both use Walker's 2-arg `resolve(steps, registry)` overload which passes `AnnotationMap.empty()`. The
`#@` annotation system is entirely unwired in desiredstate.

This design wires annotations into every desiredstate YAML surface, introduces GOAP planning metadata
annotations (`#@cost`, `#@effect`, `#@benefit`, `#@precondition`) that activate with engine classpath
presence, adds five extension annotations, and establishes a `DomainAnnotationHandler` SPI for
domain-specific annotation extensibility.

## Current State

### What Works

- `AnnotationExtractor.extract(yamlText)` → `AnnotationMap` with document-level and hierarchical
  step-level annotations
- `Walker.resolve(steps, registry, annotationMap)` — 3-arg overload merges migrated decorators and
  attaches annotations to `ResolvedStep`
- `AnnotationIntegrationTest` demonstrates the full pipeline end-to-end
- `EngineGoalPlanner` reads `GoalDefinition.metadata()` for `effect`, `cost`, `benefit` keys

### What Doesn't Work

- `GoalYamlParser` calls `Walker.resolve(rawSteps, pluginRegistry)` — 2-arg, no annotations
- `PluginParser` calls `Walker.resolve(rawSteps, registry)` — 2-arg, no annotations
- `GoalDefinition.metadata()` is populated from YAML keys (`effect:`, `cost:`), not `#@` annotations
- No desiredstate YAML file contains `#@` syntax
- No desiredstate Java class imports `AnnotationExtractor` or `AnnotationMap`

## Design

### 1. Annotation Extraction Wiring

Each parser reads raw YAML text, calls `AnnotationExtractor.extract(rawText)`, then passes the
`AnnotationMap` to Walker's 3-arg `resolve(steps, registry, annotationMap)`.

**GoalYamlParser** has one step list (achieve) — full-document extraction works directly:
- Document-level annotations → goal metadata (`#@cost`, `#@effect`, `#@benefit`, `#@precondition`,
  `#@on-failure`, `#@approval-required`, `#@condition`)
- Step-level annotations → achieve step decorators (`#@timeout`, `#@retry`, etc.)

**PluginParser** has five step-containing sections (actual-state, provision, deprovision, suspend,
resume) — full-document extraction with index remapping:

1. `AnnotationExtractor.extract(rawText)` once on the full document
2. For each section, `annotationMap.forStepRange(sectionOffset, stepCount)` creates a remapped
   sub-map with indices starting from 0
3. Pass sub-map to `Walker.resolve(sectionSteps, registry, subMap)`

### 2. AnnotationMap.forStepRange() — Platform Addition

New method on the `AnnotationMap` record:

```java
public AnnotationMap forStepRange(int offset, int count) {
    Map<String, List<Annotation>> remapped = new LinkedHashMap<>();
    for (var entry : stepAnnotations.entrySet()) {
        String key = entry.getKey();
        int dotIndex = key.indexOf('.');
        int topLevel = Integer.parseInt(dotIndex >= 0 ? key.substring(0, dotIndex) : key);
        if (topLevel >= offset && topLevel < offset + count) {
            String newKey = dotIndex >= 0
                ? (topLevel - offset) + key.substring(dotIndex)
                : String.valueOf(topLevel - offset);
            remapped.put(newKey, entry.getValue());
        }
    }
    return new AnnotationMap(documentAnnotations, remapped);
}
```

Hierarchical key remapping:
- Global `"2"` with offset 2 → `"0"`
- Global `"2.0"` → `"0.0"`
- Global `"3.1.0"` → `"1.1.0"`

Document-level annotations are preserved — they apply to the plugin as a whole.

### 3. GOAP Planning Metadata Annotations

GoalYamlParser reads GOAP annotations from the document-level `AnnotationMap` and populates
`GoalDefinition.metadata()`. The existing YAML key approach (`cost:`, `effect:`, `benefit:` as
top-level fields) is removed — `#@` annotations are the only source.

| Annotation | Metadata key | Type | Example |
|---|---|---|---|
| `#@cost(N)` | `cost` | `double` | `#@cost(5)` |
| `#@benefit(N)` | `benefit` | `double` | `#@benefit(3)` |
| `#@effect(key=value, ...)` | `effect` | `Map<String, Boolean>` | `#@effect(database=present)` |
| `#@precondition(key=value, ...)` | `precondition` | `Map<String, Boolean>` | `#@precondition(database=absent)` |

`GoalYamlParser.parseMetadata(AnnotationMap)` replaces `parseMetadata(JsonNode)`:

```java
private Map<String, Object> parseMetadata(AnnotationMap annotations) {
    Map<String, Object> metadata = new HashMap<>();
    var cost = annotations.forDocument("cost");
    if (cost != null) metadata.put("cost", Double.parseDouble(cost.stringArg(0)));
    var benefit = annotations.forDocument("benefit");
    if (benefit != null) metadata.put("benefit", Double.parseDouble(benefit.stringArg(0)));
    var effect = annotations.forDocument("effect");
    if (effect != null) metadata.put("effect", namedArgsToMap(effect));
    var precondition = annotations.forDocument("precondition");
    if (precondition != null) metadata.put("precondition", namedArgsToMap(precondition));
    return metadata.isEmpty() ? Map.of() : metadata;
}
```

**EngineGoalPlanner needs zero changes** — it reads `metadata.get("cost")`, `metadata.get("effect")`
as before. The only addition is `metadata.get("precondition")` for `#@precondition`:

```java
// In toGoapAction() — add precondition reading alongside existing effect/cost/benefit
Map<String, Boolean> preconditions = new HashMap<>();
// existing: requirements-based preconditions
for (GoalRequirement req : goal.requires()) {
    if (req instanceof GoalRequirement.Named named) {
        preconditions.put(named.goalName(), true);
    }
}
// new: annotation-based preconditions
Object preconditionMeta = goal.metadata().get("precondition");
if (preconditionMeta instanceof Map<?, ?> map) {
    map.forEach((k, v) -> preconditions.put(String.valueOf(k), Boolean.parseBoolean(String.valueOf(v))));
}
```

**Classpath-activated semantics:** The annotations are always parsed (platform AnnotationExtractor)
and always stored in `GoalDefinition.metadata()` (desiredstate GoalYamlParser). Under backward
chaining (`BackwardChainingGoalPlanner`), GOAP metadata is ignored — the planner reads only
`requires` and `satisfiedWhen`. Under GOAP (`EngineGoalPlanner`, classpath-activated), the metadata
feeds cost functions and world-state effects. Same YAML, richer semantics when engine is present.

### 4. Extension Annotations

#### 4a. `#@on-failure(skip|abort)` — Goal-Level Fault Handling

Document-level annotation on goal files. GoalYamlParser reads it and populates the `fault-policy`
metadata key. Maps to existing `ThresholdFaultPolicy` infrastructure.

```yaml
#@goal(signal-cli-installed)
#@on-failure(retry: 2, escalate: intervention)
```

GoalYamlParser maps to metadata:
```java
var onFailure = annotations.forDocument("on-failure");
if (onFailure != null) {
    metadata.put("fault-policy", parseFaultPolicy(onFailure));
}
```

The goal-to-DesiredStateGraph adapter (`GoalGraphCompiler`) reads `fault-policy` from metadata
and creates a `ThresholdFaultPolicy` for the goal's node.

#### 4b. `#@approval-required` — Goal-Level Approval Gate

Document-level annotation. GoalYamlParser reads it and sets `humanGating` on the `GoalDefinition`.
The adapter propagates to `DesiredNode.humanGating`.

```yaml
#@goal(production-deployment)
#@approval-required
```

This maps to `HumanGating.PROVISION_ONLY` on the compiled `DesiredNode`. The existing
`PlanApprovalPolicy` / `HumanNodeHandler` infrastructure handles the rest.

New field on `GoalDefinition`: `HumanGating humanGating` (default `NONE`).

#### 4c. `#@condition(${spec.enabled})` — Conditional Goal Inclusion

Document-level annotation. Evaluated at discovery time (Quarkus deployment / Spring startup).
Goals whose condition evaluates to false are not registered.

```yaml
#@goal(optional-monitoring)
#@condition(${config.monitoring.enabled})
```

Semantics: `#@condition` answers "is this goal relevant to this deployment?" — not "is this goal
satisfied?" (that's `#@satisfied-when`). Evaluated once at startup against `DomainVariableSource`
beans.

GoalDiscovery filters:
```java
if (annotations.forDocument("condition") != null) {
    String expr = annotations.forDocument("condition").stringArg(0);
    Object resolved = variableResolver.resolve(expr);
    if (!Truthiness.isTrue(resolved)) {
        continue; // skip this goal
    }
}
```

Uses existing platform infrastructure: `VariableResolver.resolve()` for `${...}` interpolation,
`Truthiness.isTrue()` (yaml-core) for boolean evaluation of the resolved value. No new platform
methods needed.

#### 4d. `#@audit(name)` — Step-Level Audit Trail Naming

Step-level annotation. Walker already preserves this on `ResolvedStep.annotations()` — no parsing
changes needed. The consumer is the execution layer.

```yaml
#@achieve
  #@audit(install-signal-cli)
  - process:
      command: brew
      args: [install, signal-cli]
```

`NodeStepExecutor` reads the `audit` annotation from the step being executed and includes the
audit name in emitted CloudEvent data:

```java
List<Annotation> stepAnnotations = step.annotations();
var audit = stepAnnotations.stream()
    .filter(a -> "audit".equals(a.name()))
    .findFirst();
// Include audit.stringArg(0) in CloudEvent data alongside nodeId and step type
```

`ReconciliationEventEmitter` enriches `ReconciliationCompletedData` with audit names from steps
that executed in the cycle.

#### 4e. `DomainAnnotationHandler` SPI — Custom Annotation Registry

New SPI in platform `yaml-step-runtime`, next to Walker:

```java
public interface DomainAnnotationHandler {
    Set<String> handledAnnotations();
    void process(ResolvedStep step, List<Annotation> annotations, AnnotationContext ctx);
}
```

```java
public record AnnotationContext(
    String documentType,  // "goal", "plugin", "playbook"
    Map<String, Object> documentMetadata
) {}
```

Walker discovers `DomainAnnotationHandler` implementations via its existing registry pattern.
After merging migrated decorators and attaching annotations to the step, Walker calls each
handler whose `handledAnnotations()` matches:

```java
for (DomainAnnotationHandler handler : handlers) {
    List<Annotation> matching = stepAnnotations.stream()
        .filter(a -> handler.handledAnnotations().contains(a.name()))
        .toList();
    if (!matching.isEmpty()) {
        handler.process(step, matching, ctx);
    }
}
```

**Validation:** Walker logs a warning for step-level annotations that are neither migrated
decorators nor handled by any `DomainAnnotationHandler`. This catches typos (`#@timout` instead
of `#@timeout`) without breaking unknown-to-this-deployment annotations.

### 5. Annotation Vocabulary Summary

After this work, the full `#@` annotation vocabulary:

| Annotation | Scope | Surface | Consumer | Classpath-activated |
|---|---|---|---|---|
| `#@timeout(duration)` | step | all | Walker → decorators | no |
| `#@retry(count)` | step | all | Walker → decorators | no |
| `#@delay(duration)` | step | all | Walker → decorators | no |
| `#@priority(N)` | step | all | Walker → decorators | no |
| `#@resource(name)` | step | all | Walker → decorators | no |
| `#@background` | step | all | Walker → decorators | no |
| `#@on-error(action)` | step | all | Walker → decorators | no |
| `#@trigger(event)` | step | all | Walker → decorators | no |
| `#@semaphore(name)` | step | all | Walker → decorators | no |
| `#@at(schedule)` | step | all | Walker → decorators | no |
| `#@cancel(condition)` | step | all | Walker → decorators | no |
| `#@mutex(name)` | step | all | Walker → decorators | no |
| `#@inject(type)` | step | all | InjectionResolver | no |
| `#@audit(name)` | step | all | NodeStepExecutor → CloudEvent | no |
| `#@goal(name)` | document | goal | GoalYamlParser | no |
| `#@description(text)` | document | goal, playbook | GoalYamlParser, PlaybookRunnerCore | no |
| `#@provides(capabilities)` | document | goal | GoalYamlParser | no |
| `#@requires(goals)` | document | goal | GoalYamlParser | no |
| `#@satisfied-when` | document | goal | GoalYamlParser | no |
| `#@achieve` | document | goal | GoalYamlParser | no |
| `#@on-failure(policy)` | document | goal | GoalYamlParser → fault-policy metadata | no |
| `#@approval-required` | document | goal | GoalYamlParser → humanGating | no |
| `#@condition(expr)` | document | goal | GoalDiscovery filter | no |
| `#@cost(N)` | document | goal | GoalYamlParser → metadata | engine (GOAP) |
| `#@benefit(N)` | document | goal | GoalYamlParser → metadata | engine (GOAP) |
| `#@effect(key=val)` | document | goal | GoalYamlParser → metadata | engine (GOAP) |
| `#@precondition(key=val)` | document | goal | GoalYamlParser → metadata | engine (GOAP) |

### 6. Annotation Composition

Multiple annotations on the same step work independently — Walker processes each annotation
in declaration order. `#@retry(3) #@timeout(30s)` on a step produces both `decorators.retry=3`
and `decorators.timeout="30s"`.

Duplicate annotation names on the same step are rejected by `AnnotationExtractor` (existing
validation at lines 99-106).

### 7. Build-Time Validation

Quarkus deployment modules (`plugin/deployment`, `goal/yaml` if it has a deployment module) should
validate annotation usage:

- Known annotation names are validated against the vocabulary table + `DomainAnnotationHandler`
  registered annotations
- Unknown annotations produce a build-time warning (not error — allows forward compatibility)
- Document-level annotations are validated against the document type (e.g., `#@cost` on a plugin
  file produces a warning — it's only meaningful on goal files)

### 8. Documentation Updates

- Plugin authoring guide: add `#@` annotation examples for provision/deprovision/actual-state steps
- Goal YAML guide: add `#@` annotation examples for GOAP metadata and extension annotations
- Annotation reference: new document listing all annotations, their scope, surface, and behavior
- Update existing goal YAML examples in `META-INF/desiredstate/goals/` to use `#@` annotations
  instead of YAML keys for cost/effect/benefit

### 9. Blog Revision

Four existing blog entries to update with `#@` annotation mentions:

1. **"Stop Maintaining Your Own Step Parser"** — mention `#@` as a Walker benefit: annotations
   travel with steps through resolution, no custom metadata handling needed
2. **"Write a Record, Get a Runtime"** — show `#@timeout`, `#@retry` on plugin provision steps
3. **"Declare the Goal, Not the Steps"** — show `#@cost`, `#@effect` on goal declarations,
   `#@timeout` on achieve steps, classpath-conditional GOAP activation
4. **"Three Surfaces, One Planner"** — mention `#@` as a cross-surface capability that adapts
   to classpath composition

## Testing

### Verification Tests (Section 1)

Each test verifies that `#@` annotations placed on YAML steps are correctly extracted, passed
through Walker, and appear on `ResolvedStep.decorators()` or `ResolvedStep.annotations()`.

| Test | Surface | Annotation | Verifies |
|---|---|---|---|
| `#@timeout` on plugin provision step | plugin | step-level | decorators.timeout set |
| `#@retry` on plugin deprovision step | plugin | step-level | decorators.retry set |
| `#@inject` on plugin actual-state step | plugin | step-level | InjectionBinding extracted |
| `#@timeout` on goal achieve step | goal | step-level | decorators.timeout set |
| `#@retry` on goal achieve step | goal | step-level | decorators.retry set |
| `#@inject` on goal achieve step | goal | step-level | InjectionBinding extracted |
| Annotation on each plugin section | plugin | step-level | Per-section extraction + forStepRange works |
| Multiple annotations on same step | both | step-level | Composition works |

### GOAP Annotation Tests (Section 2)

| Test | Verifies |
|---|---|
| `#@cost(5)` populates metadata.cost = 5.0 | GoalYamlParser annotation → metadata |
| `#@effect(database=present)` populates metadata.effect map | GoalYamlParser annotation → metadata |
| `#@benefit(3)` populates metadata.benefit = 3.0 | GoalYamlParser annotation → metadata |
| `#@precondition(database=absent)` populates metadata.precondition map | GoalYamlParser annotation → metadata |
| EngineGoalPlanner reads #@-sourced metadata | End-to-end annotation → GOAP planning |
| BackwardChainingGoalPlanner ignores GOAP annotations | Classpath-conditional behavior |
| Same goal YAML, different plans under backward chaining vs GOAP | Classpath-activated semantics |

### Extension Annotation Tests (Section 3)

| Test | Verifies |
|---|---|
| `#@on-failure(retry: 2, escalate: intervention)` → fault-policy metadata | GoalYamlParser |
| Goal with #@on-failure, achievement fails → ThresholdFaultPolicy fires | End-to-end |
| `#@approval-required` → humanGating on GoalDefinition | GoalYamlParser |
| Goal with #@approval-required → HumanNodeHandler routes provision | End-to-end |
| `#@condition(${config.enabled})` with enabled=true → goal registered | GoalDiscovery |
| `#@condition(${config.enabled})` with enabled=false → goal not registered | GoalDiscovery |
| `#@audit(step-name)` preserved on ResolvedStep.annotations() | Walker |
| `#@audit(step-name)` appears in emitted CloudEvent data | NodeStepExecutor |
| DomainAnnotationHandler receives matching annotations | Walker + SPI |
| Unknown annotation produces warning (not error) | Walker validation |

### Infrastructure Tests (Section 5)

| Test | Verifies |
|---|---|
| `AnnotationMap.forStepRange(offset, count)` remaps indices correctly | Platform |
| `forStepRange` with hierarchical keys ("2.0.1") remaps correctly | Platform |
| `forStepRange` preserves document-level annotations | Platform |
| Annotation composition: `#@retry(3) #@timeout(30s)` on same step | Platform |

## Module Changes

### Platform

| Module | Change |
|---|---|
| `yaml-core` | Add `AnnotationMap.forStepRange(int offset, int count)` |
| `yaml-step-runtime` | Add `DomainAnnotationHandler` SPI, Walker calls handlers after migrated decorators, unknown annotation warnings |
| `yaml-step-runtime` | Add `AnnotationContext` record |

### Desiredstate

| Module | Change |
|---|---|
| `goal/yaml` | `GoalYamlParser` — call `AnnotationExtractor.extract()`, pass `AnnotationMap` to Walker 3-arg resolve, `parseMetadata(AnnotationMap)` replaces `parseMetadata(JsonNode)`, read `#@on-failure`, `#@approval-required`, `#@condition` |
| `goal/core` | `GoalDefinition` — add `humanGating` field (default NONE) |
| `goal/core` | Remove YAML key support for `effect:`, `cost:`, `benefit:` fields |
| `goal/runtime` | `GoalDiscovery` — evaluate `#@condition` expressions, filter goals |
| `plugin/runtime` | `PluginParser` — call `AnnotationExtractor.extract()`, use `forStepRange()` per section, pass sub-maps to Walker 3-arg resolve |
| `goal/adapter-ds` | `GoalGraphCompiler` — read `fault-policy` metadata for `ThresholdFaultPolicy`, propagate `humanGating` to `DesiredNode` |

### Engine

| Module | Change |
|---|---|
| `goal-adapter` | `EngineGoalPlanner.toGoapAction()` — read `precondition` from metadata alongside existing `effect`/`cost`/`benefit` |

### YAML File Updates

All existing goal YAML files in `META-INF/desiredstate/goals/` updated to use `#@` annotations
for GOAP metadata instead of YAML keys.

## References

- platform `AnnotationExtractor.java`, `AnnotationParser.java`, `AnnotationMap.java` — annotation infrastructure
- platform `Walker.java` — step resolution with annotation merging, MIGRATED_DECORATORS set
- platform `AnnotationIntegrationTest.java` — end-to-end annotation pipeline test
- desiredstate `GoalYamlParser.java:134` — Walker 2-arg call (the gap)
- desiredstate `GoalYamlParser.java:156-163` — parseMetadata from YAML keys (to be replaced)
- desiredstate `PluginParser.java:138` — Walker 2-arg call (the gap)
- desiredstate `GoalDefinition.java:10` — metadata field
- engine `EngineGoalPlanner.java:115-143` — hasGoapMetadata/toGoapAction
- engine `GoapPlanner.java:38-106` — A* search with cost/benefit/effect
- Goal/playbook unification spec: `docs/specs/goal-playbook-unification/2026-11-30-goal-playbook-unification-design.md`
- Plugin YAML consolidation spec: `docs/specs/issue-255-plugin-yaml-consolidation/`
- Plugin YAML consolidation decisions: workspace `specs/issue-255-plugin-yaml-consolidation/decisions.md` (D1-D4)
