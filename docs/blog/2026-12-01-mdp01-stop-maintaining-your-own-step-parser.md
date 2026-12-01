---
layout: post
title: "Stop Maintaining Your Own Step Parser"
date: 2026-12-01
entry_type: note
subtype: diary
projects: [casehubio/casehub-desiredstate, casehubio/platform]
tags: [walker, plugin-yaml, apt, domain-variable-source, consolidation]
series: issue-249-goal-playbook-unification
---

# Stop Maintaining Your Own Step Parser

*Continues from [Four Repos, One Goal Model](2026-11-30-mdp01-four-repos-one-goal-model.md).*

Desiredstate's plugin YAML surface had its own step parser. `PluginParser.parseSteps()` — 42 lines of `JsonNode` iteration that read step arrays and produced flat `PluginStep` records. No if/else. No parallel. No try/catch. Just `{ primitiveName: { params } }`, one at a time.

Meanwhile, platform's Walker does the same job with full control flow across 14 `ResolvedStep` variants. The plugin module already depended on `yaml-step-runtime` for execution via `StructuralStepEvaluator` — it just wasn't using Walker for parsing.

The same pattern repeated for primitives. Platform had `@Plugin` records with APT code generation: you write a Java record, annotate it, and the processor generates the `Action` implementation, JSON Schema, and registry manifest. Desiredstate had four hand-coded `Action` implementations registered through a manual `DesiredStatePrimitiveRegistrar` with a `WriterAction` fallback for missing step types. The registrar was 83 lines doing what APT does at compile time.

And variable resolution. `${spec.name}` and `${auth.token}` were wired manually via `VariableResolver.withObjectScope("spec", specFields::get)` — duplicated verbatim in `YamlPluginProvisioner` and `YamlPluginActualStateAdapter`. Platform already had a `DomainVariableSource` interface for this, used by `PlatformVariableSource` for `${platform.os}`. Nobody had connected the two.

Three parallel infrastructures doing the same thing, slightly worse.

## What Changed

![Before/After](images/plugin-yaml-before-after.svg)

**Walker adoption.** `PluginParser.parseSteps()` now converts the `JsonNode` array to `List<Map<String,Object>>` via Jackson and passes it to `Walker.resolve()`. The old 42-line flat parser stays as a fallback when no `PluginRegistry` is available (build-time validation in the deployment module). Plugin YAML now supports the full structural vocabulary — `if:`, `parallel:`, `try:/catch:`, `match:`, `select:` — in provision, deprovision, suspend, resume, and actual-state step lists.

**@Plugin records.** `CompareStatePlugin`, `JsonExtractPlugin`, `GraphqlCallPlugin`, `ApprovalGatePlugin` — four records replacing four hand-coded classes. The APT processor generates the binder, schema, and registry entry. One detail I didn't know going in: the processor auto-converts camelCase record component names to kebab-case YAML keys. So `absentWhen` in Java becomes `absent-when` in YAML, matching the existing schema without any YAML changes.

The manual registrar chain — `DesiredStatePrimitiveRegistrar`, `WriterAction`, `BUILT_IN_PRIMITIVES` gap-filling — is gone. `AptPluginSource.populate(registry)` handles everything. Net deletion: 870 lines.

**DomainVariableSource.** `SpecVariableSource` and `AuthVariableSource` are per-execution instances created with the specific node's data. Not CDI singletons — `${spec.name}` resolves to different values depending on which node is being provisioned. `VariableResolver.withDomainSources()` on the platform side auto-registers each source's prefix as an object scope.

**Goal achieve blocks.** `GoalDefinition.achieve()` changed from `List<AchieveAction>` to `List<ResolvedStep>`. `GoalYamlParser` calls Walker for achieve sections the same way `PluginParser` does for step sections. `AchieveAction` — the flat record with `stepType`, `params`, `condition` — is deleted. Goal achieve blocks now support the same control flow as plugin YAML.

## The Interesting Bit

The @Plugin binder pattern solves a dependency injection problem I hadn't thought through. The old `CompareStatePrimitive` needed a `ConditionEvaluator` — a CDI bean. The manual registrar looked up the evaluator from CDI and passed it to the constructor. The @Plugin pattern handles this differently: record components are the YAML parameters (what the user writes), `@Execute` method parameters are the CDI-injected services (what the runtime provides). The APT-generated binder mediates between the two.

```java
@Plugin(value = "compare-state", capability = "desired-state")
public record CompareStatePlugin(
        @Optional String absentWhen,
        @Optional String driftedWhen,
        @Optional String presentWhen) {

    @Execute
    public Result run(ConditionEvaluator conditionEvaluator) {
        // record components are YAML params
        // method params are CDI services
    }
}
```

Clean separation. The record is the schema. The method is the execution. The binder is generated.

## What This Opens Up

Plugin authors can now use `if:` blocks in provision steps to handle platform differences, `parallel:` for independent setup tasks, `try:/catch:` for graceful degradation. Before this, every step ran flat and sequential — the structural vocabulary existed in the platform but was invisible to plugins.

The DomainVariableSource bridge is a platform feature now, not a desiredstate hack. Any domain that contributes variables — spec, auth, or something new — just implements the interface and the resolver picks it up.
