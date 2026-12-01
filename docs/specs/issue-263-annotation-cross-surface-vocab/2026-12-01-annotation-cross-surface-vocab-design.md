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

#### The AnnotationExtractor gap

`AnnotationExtractor.extract()` enters step-counting mode only on two triggers: a line matching
`steps:` or the YAML document separator `---`. Goal YAML uses `achieve:` as its step container —
the extractor does not recognize it. Additionally, once `inSteps` is set, it never resets —
multi-section plugin YAML produces entangled hierarchical indices across all sections.

#### Platform addition: `AnnotationExtractor.extractSection()`

New static method on `AnnotationExtractor`:

```java
public static AnnotationMap extractSection(String sectionText)
```

Enters step mode immediately — all `- ` list items are steps from the start. `#@` annotations
before the first `- ` are document-level. This method is designed for callers that already know
their text fragment contains a step list.

The existing `extract(String yamlText)` is unchanged — it continues to work for playbook YAML
where `steps:` and `---` are the correct triggers.

#### GoalYamlParser — two-pass extraction

GoalYamlParser has one step list (`achieve:`) plus document-level goal annotations:

1. `AnnotationExtractor.extract(rawText)` on the full document — captures document-level
   annotations (`#@cost`, `#@effect`, `#@goal`, `#@on-failure`, `#@approval-required`,
   `#@condition`). Step-level annotations are ignored (extractor never enters step mode
   because there is no `steps:` trigger — this is correct).
2. Extract the raw text of the `achieve:` section via line scanning (find `achieve:` at the
   goal document's indentation level, capture all lines until the next top-level key or EOF).
3. `AnnotationExtractor.extractSection(achieveRawText)` — captures step-level annotations
   (`#@timeout`, `#@retry`, etc.) with correct indices starting from 0.
4. Pass the step `AnnotationMap` to `Walker.resolve(achieveSteps, registry, stepAnnotationMap)`.

GoalYamlParser already reads the full YAML text for Jackson parsing. The achieve section line
scanning adds minimal overhead.

GoalYamlParser gains a `PluginRegistry` constructor parameter (currently the no-arg constructor
passes `null`). GoalDiscovery must provide a `PluginRegistry` to enable Walker resolution of
achieve steps.

#### PluginParser — per-section extraction

PluginParser has five step-containing sections (actual-state, provision, deprovision, suspend,
resume):

1. `AnnotationExtractor.extract(rawText)` on the full document — captures document-level
   plugin annotations.
2. For each step section: extract the section's raw text via line scanning (find the section
   key, capture all lines at deeper indentation until the next peer-level key).
3. `AnnotationExtractor.extractSection(sectionRawText)` per section — step indices start
   from 0 for each section independently.
4. Pass per-section `AnnotationMap` to `Walker.resolve(sectionSteps, registry, sectionMap)`.

This avoids the index entanglement problem entirely — each section gets its own independent
extraction pass with correct indices.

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

`GoalYamlParser.parseMetadata(AnnotationMap)` replaces `parseMetadata(JsonNode)`.
`AnnotationMap.forDocument(String)` returns `Optional<Annotation>`:

```java
private Map<String, Object> parseMetadata(AnnotationMap annotations) {
    Map<String, Object> metadata = new HashMap<>();
    annotations.forDocument("cost").ifPresent(a ->
        metadata.put("cost", Double.parseDouble(a.stringArg(0))));
    annotations.forDocument("benefit").ifPresent(a ->
        metadata.put("benefit", Double.parseDouble(a.stringArg(0))));
    annotations.forDocument("effect").ifPresent(a ->
        metadata.put("effect", annotationArgsToMap(a)));
    annotations.forDocument("precondition").ifPresent(a ->
        metadata.put("precondition", annotationArgsToMap(a)));
    return metadata.isEmpty() ? Map.of() : metadata;
}

private static Map<String, Boolean> annotationArgsToMap(Annotation annotation) {
    Map<String, Boolean> map = new LinkedHashMap<>();
    for (AnnotationArg arg : annotation.args()) {
        if (arg instanceof AnnotationArg.Named named) {
            map.put(named.name(), parseBooleanValue(named.value()));
        }
    }
    return map;
}

private static boolean parseBooleanValue(String value) {
    return switch (value) {
        case "present", "true", "yes" -> true;
        case "absent", "false", "no" -> false;
        default -> Boolean.parseBoolean(value);
    };
}
```

The `annotationArgsToMap()` utility iterates `Annotation.args()`, collecting `Named` args into
a map. The boolean mapping is explicit: `present`/`true`/`yes` → true, `absent`/`false`/`no` →
false. This supports the natural `#@effect(database=present)` syntax.

Also remove `fault-policy:` from YAML key parsing (replaced by `#@on-failure`).

**EngineGoalPlanner** — existing `cost`/`effect`/`benefit` metadata reading is unchanged.
One addition: `precondition` reading and `hasGoapMetadata()` update:

```java
// hasGoapMetadata() — add "precondition" to the check
private boolean hasGoapMetadata(GoalDefinition goal) {
    return goal.metadata().containsKey("effect")
        || goal.metadata().containsKey("cost")
        || goal.metadata().containsKey("benefit")
        || goal.metadata().containsKey("precondition");
}

// toGoapAction() — add precondition reading alongside existing effect/cost/benefit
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

#### 4a. `#@on-failure(skip|abort|retry)` — Goal-Level Fault Handling

Document-level annotation on goal files. GoalYamlParser reads it and populates the `fault-policy`
metadata key. Convention-based mapping to `ThresholdFaultPolicy`:

```yaml
#@goal(signal-cli-installed)
#@on-failure(retry)
```

Annotation syntax maps to ThresholdFaultPolicy via conventions:

| Syntax | ThresholdFaultPolicy mapping |
|---|---|
| `#@on-failure(skip)` | No fault policy — faults are ignored |
| `#@on-failure(abort)` | Single tier: threshold=1, action=fail (immediate stop) |
| `#@on-failure(retry)` | Single tier: threshold=3, action=retry (3 attempts before fault) |
| `#@on-failure(retry, escalate: review)` | Two tiers: threshold=1→retry, threshold=3→addReviewNode |

Default fault types: `PROVISION_FAILED`, `ACHIEVEMENT_FAILED`. Namespace: derived from goal name.
FaultCountStore: injected via CDI (uses whichever store is on classpath).

GoalYamlParser maps to metadata:
```java
annotations.forDocument("on-failure").ifPresent(a ->
    metadata.put("fault-policy", parseFaultPolicy(a)));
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

New field on `GoalDefinition`: `HumanGating humanGating` added after `forEach` (10th component).
Pre-release, no backward compatibility needed — all callers (GoalYamlParser, tests, adapters)
update to the new canonical constructor. The existing secondary constructor gains a `humanGating`
parameter. `GoalGraphCompiler.compile()` reads `goal.humanGating()` and propagates to
`DesiredNode` via `GoalNodeSpec` (which wraps `GoalDefinition`).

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

**GoalDiscovery infrastructure changes:** GoalDiscovery currently constructs `new GoalYamlParser()`
(no-arg, null PluginRegistry) and has no `VariableResolver`. To support `#@condition`:

1. `GoalYamlParser.parse()` returns a new `GoalParseResult(GoalDefinition goal, AnnotationMap annotations)`
   instead of just `GoalDefinition`. The AnnotationMap is needed by GoalDiscovery for condition
   evaluation.
2. `GoalDiscovery` gains constructor parameters: `PluginRegistry` (for Walker step resolution in
   achieve blocks) and `VariableResolver` (for condition evaluation). In Quarkus deployment, these
   come from build items. In Spring auto-config, they come from bean injection.
3. GoalDiscovery filters after parsing:

```java
GoalParseResult result = parser.parse(yamlText);
Optional<Annotation> condition = result.annotations().forDocument("condition");
if (condition.isPresent()) {
    String expr = condition.get().stringArg(0);
    Object resolved = variableResolver.resolve(expr);
    if (!Truthiness.isTrue(resolved)) {
        continue; // skip this goal
    }
}
```

Uses existing platform infrastructure: `VariableResolver.resolve()` for `${...}` interpolation,
`Truthiness.isTrue()` (yaml-core) for boolean evaluation of the resolved value.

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

The consumer is the **plugin step execution pipeline** (`YamlPluginProvisioner` → `CatalogStepRunner`),
not `NodeStepExecutor` (which operates on `DesiredNode` objects, not `ResolvedStep`).

`CatalogStepRunner` or `StructuralStepEvaluator` reads the `audit` annotation from the
`ResolvedStep` being executed and includes the audit name in emitted CloudEvent data:

```java
List<Annotation> stepAnnotations = step.annotations();
var audit = stepAnnotations.stream()
    .filter(a -> "audit".equals(a.name()))
    .findFirst();
// Include audit.get().stringArg(0) in CloudEvent data alongside nodeId and step type
```

CloudEvent enrichment happens at the step execution layer where `ResolvedStep` is available,
not at the desired-state node layer.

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

**Discovery mechanism:** Walker is a final class with static methods — it has no instance state
or CDI injection. Handlers are passed as an additional parameter via a new `resolve()` overload:

```java
public static List<ResolvedStep> resolve(
        List<Map<String, Object>> steps,
        PluginRegistry registry,
        AnnotationMap annotations,
        List<DomainAnnotationHandler> handlers) {
    // existing resolution logic, then:
    // after merging migrated decorators and attaching annotations to each step,
    // call handlers for non-migrated annotations
}
```

The existing 2-arg and 3-arg overloads delegate to this 4-arg version with
`List.of()` for handlers (backward compatible).

After merging migrated decorators, Walker calls each handler whose `handledAnnotations()`
matches:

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

Callers (GoalYamlParser, PluginParser, PlaybookRunnerCore) collect `DomainAnnotationHandler`
implementations via CDI `Instance<DomainAnnotationHandler>` and pass them to Walker.

**Validation:** Walker logs a warning (deduplicated per annotation name, not per step) for
step-level annotations that are neither migrated decorators nor handled by any
`DomainAnnotationHandler`. This catches typos (`#@timout` instead of `#@timeout`) without
flooding logs for unknown-to-this-deployment annotations.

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
| `#@audit(name)` | step | all | CatalogStepRunner → CloudEvent | no |
| `#@goal(name)` | document | goal | GoalYamlParser | no |
| `#@description(text)` | document | goal | GoalYamlParser | no |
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
| Annotation on each plugin section | plugin | step-level | Per-section extractSection works |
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
| `#@audit(step-name)` appears in emitted CloudEvent data | CatalogStepRunner |
| DomainAnnotationHandler receives matching annotations | Walker + SPI |
| Unknown annotation produces warning (not error) | Walker validation |

### Infrastructure Tests (Section 5)

| Test | Verifies |
|---|---|
| `AnnotationExtractor.extractSection()` enters step mode immediately | Platform |
| `extractSection` with `#@` before first `- ` → document-level annotations | Platform |
| `extractSection` with `#@` before `- ` items → step-level annotations | Platform |
| `extractSection` hierarchical keys for nested blocks | Platform |
| Annotation composition: `#@retry(3) #@timeout(30s)` on same step | Platform |
| Walker 4-arg resolve calls DomainAnnotationHandler for matching annotations | Platform |
| Walker 4-arg resolve logs deduplicated warning for unknown annotations | Platform |

## Module Changes

### Platform

| Module | Change |
|---|---|
| `yaml-core` | Add `AnnotationExtractor.extractSection(String sectionText)` — enters step mode immediately |
| `yaml-step-runtime` | Add `DomainAnnotationHandler` SPI, `AnnotationContext` record |
| `yaml-step-runtime` | Walker: new 4-arg `resolve()` overload accepting `List<DomainAnnotationHandler>`, deduplicated unknown annotation warnings |

### Desiredstate

| Module | Change |
|---|---|
| `goal/yaml` | `GoalYamlParser` — two-pass extraction: `extract()` for document-level, `extractSection()` for achieve steps. `parseMetadata(AnnotationMap)` replaces `parseMetadata(JsonNode)`. Add `annotationArgsToMap()` utility. Add `PluginRegistry` constructor parameter. Return `GoalParseResult(GoalDefinition, AnnotationMap)` from `parse()`. Read `#@on-failure`, `#@approval-required`, `#@condition`, `#@cost`, `#@effect`, `#@benefit`, `#@precondition` |
| `goal/core` | `GoalDefinition` — add `humanGating` field (10th component, default NONE). Remove `effect:`, `cost:`, `benefit:`, `fault-policy:` YAML key support |
| `goal/runtime` | `GoalDiscovery` — gain `PluginRegistry` + `VariableResolver` constructor params. Use `GoalParseResult.annotations()` for `#@condition` evaluation |
| `plugin/runtime` | `PluginParser` — per-section `extractSection()` for each step-containing section, pass per-section `AnnotationMap` to Walker 4-arg resolve |
| `goal/adapter-ds` | `GoalGraphCompiler` — read `fault-policy` metadata for `ThresholdFaultPolicy`, read `goal.humanGating()` and propagate to `DesiredNode` via `GoalNodeSpec` |

### Engine

| Module | Change |
|---|---|
| `goal-adapter` | `EngineGoalPlanner` — `hasGoapMetadata()` add `"precondition"` check. `toGoapAction()` — read `precondition` from metadata alongside existing `effect`/`cost`/`benefit` |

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
