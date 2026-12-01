---
layout: post
title: "Three Surfaces, One Planner"
date: 2026-12-01
entry_type: article
subtype: technical
projects: [casehubio/casehub-desiredstate, casehubio/engine, casehubio/connectors, casehubio/casehub-ops]
tags: [goal-model, annotations, yaml, bridge-manifests, declarative, surfaces, playbooks]
series: issue-249-goal-playbook-unification
---

# Three Surfaces, One Planner

*Continues from [Declare the Goal, Not the Steps](2026-12-01-mdp04-declare-the-goal-not-the-steps.md).*

The goal model has one runtime type — `GoalDefinition` — and three ways to produce it. YAML files in `META-INF/desiredstate/goals/`. Java annotations on classes. Bridge manifests that extract goals from infrastructure-as-code tooling. All three compile to the same record, feed the same planner, and produce the same `DesiredStateGraph` nodes. The authoring choice doesn't affect the runtime path.

![Three surfaces converging to one runtime](images/goal-surfaces-to-runtime.svg)

This isn't surface proliferation for its own sake. Each surface exists because a different author needs it, and asking that author to use the wrong surface creates friction that the goal model is supposed to eliminate.

## YAML: The Ops Surface

YAML goals are for infrastructure operators, platform teams, and domain authors who think in terms of configuration, not code. Drop a `.yaml` file in `META-INF/desiredstate/goals/`, and `GoalDiscovery` picks it up at startup. No Java. No compilation. No annotation processing.

```yaml
goal: database-available
provides:
  - database
satisfied-when:
  - port-check:
      host: ${spec.dbHost}
      port: 5432
achieve:
  - rest-request:
      url: ${spec.provisionEndpoint}
      method: POST
      body: '{"engine": "postgres", "version": "${spec.dbVersion}"}'
```

The YAML surface is the right choice when the goal author is closer to the deployment environment than to the codebase. An SRE who manages database provisioning knows what port to check and what API to call. Asking them to write a Java class with annotations is an unnecessary impediment — they're not shipping a JAR, they're shipping a configuration artifact.

YAML goals also compose naturally with the rest of the YAML plugin surface. The `achieve` block uses the same step vocabulary as plugin YAML — `rest-request`, `command-check`, `graphql-call`, or any `@Plugin` primitive registered in the `PluginRegistry`. The `satisfied-when` block uses condition probes — `health-check`, `port-check`, `command-check` — through the same `ConditionProbeEvaluator` path. A YAML goal is a first-class citizen of the step execution infrastructure, not a second-class wrapper around it.

Variable resolution works identically: `${spec.dbHost}` resolves through `SpecVariableSource`, `${auth.apiKey}` through `AuthVariableSource`. The YAML author doesn't know or care about the resolution chain — they write `${}` expressions and the resolver handles them.

## Annotations: The Java Surface

Java annotations are for developers building domain modules that ship as JARs. The annotations produce `GoalDefinition` records at scan time via `GoalAnnotationScanner`, and the resulting goals are indistinguishable from YAML-parsed ones at the registry level.

```java
@Goal(value = "signal-cli-installed",
      description = "signal-cli binary available on PATH",
      priority = 10)
@Provides({"command:signal-cli"})
@Requires({"homebrew"})
@SatisfiedWhen(step = "command-check",
               params = {"command=signal-cli --version"})
class SignalCliInstalledGoal {
}
```

The class body is empty. All the information is in the annotations. `@Goal` names it and sets priority. `@Provides` declares capabilities. `@Requires` declares dependencies — resolved against named goals or capabilities. `@SatisfiedWhen` wires a condition probe by step type and parameters.

For goals that need programmatic achieve logic — business rules, conditional branching, integration with domain services — `@Achieve` goes on a method:

```java
@Goal("schema-migrated")
@Requires({"database-available"})
@SatisfiedWhen(step = "command-check",
               params = {"command=psql -c 'SELECT 1 FROM schema_version'"})
class SchemaMigrationGoal {

    @Achieve
    void migrate() {
        // Flyway, Liquibase, or custom migration logic
    }
}
```

The annotation surface is the right choice when goals are part of a module's contract — when they ship with the JAR and their lifecycle is tied to the module's version. A connector module that declares `signal-cli-installed` as a goal is saying: this goal is part of my API. It compiles with the module, it's validated by the annotation processor, and it's discoverable via Jandex index without classpath scanning.

The difference from YAML isn't capability — both produce the same `GoalDefinition`. It's ownership. YAML goals are owned by the deployment. Annotation goals are owned by the module. The same goal might start as YAML during prototyping and graduate to an annotation when it stabilises into a shipped module.

## Bridge Manifests: The Infrastructure-as-Code Surface

The third surface is implicit. Bridge manifests — Terraform, Ansible, or custom infrastructure-as-code tooling — describe infrastructure resources with lifecycle operations (provision, deprovision, actual-state). `BridgeDiscovery` extracts goal-compatible information from these manifests: what a resource provides, what it depends on, and how to check its state.

A Terraform bridge manifest describing an RDS instance already contains the information a goal needs: the resource type (what it provides), its dependencies on VPC and subnet (what it requires), and a health check endpoint (how to verify it). `BridgeDiscovery` doesn't create `GoalDefinition` records directly — it produces `BridgeDescriptor` records that the runtime wires into `NodeProvisioner` and `ActualStateAdapter` SPIs. But the conceptual model is the same: declare what exists, what it needs, and how to check it.

The bridge surface matters because it means infrastructure already described in Terraform or Ansible modules doesn't need to be re-described as goals. The bridge adapter translates the existing declarations into the desired-state runtime's vocabulary. A Terraform module that provisions a database, a goal YAML that checks whether the database is running, and an Ansible playbook that configures the schema can all participate in the same planning graph — each authored in its natural format.

## Why Three Surfaces Instead of One

A single surface would be simpler to document and simpler to maintain. But it would be wrong for at least two of the three audiences.

YAML-only would alienate Java module developers. Their goals are code — they version with the module, they're validated at compile time, they're refactored with IDE tooling. Asking them to maintain separate YAML files alongside their Java module is the kind of impedance mismatch that causes the YAML to drift from the code and eventually be ignored.

Annotations-only would alienate operators. They don't compile JARs. They configure systems. A goal definition that requires a Java class, an annotation processor, and a Jandex index to express "check if port 5432 is open" is infrastructure authoring at the wrong altitude.

Bridge-only would miss the problem entirely. Not every goal corresponds to an infrastructure resource managed by Terraform or Ansible. Application-level goals — schema migration, service registration, health verification — don't have bridge manifests because they're not infrastructure.

The three surfaces exist because the goal model serves three communities. The convergence point — `GoalDefinition` → `GoalRegistry` → `GoalPlanner` → `GoalGraphCompiler` → `DesiredStateGraph` → `ReconciliationLoop` — is the same regardless. A backward-chaining plan built from YAML goals behaves identically to one built from annotation goals. The planner doesn't know and doesn't care where the goals came from.

## The Desiredstate Surface Pattern

This three-surface approach isn't unique to goals. The desired-state runtime has the same pattern for graph declarations:

| Surface | Author | Discovery | Compile target |
|---------|--------|-----------|----------------|
| YAML graphs | Operators | `META-INF/desiredstate/*.yaml` | `GoalCompiler<Void>` |
| `@DesiredState` + `@Node` | Java developers | Jandex annotation scan | `GoalCompiler<Void>` |
| TypeScript DSL | Frontend developers | `META-INF/desiredstate/*.ds.json` | `GoalCompiler<Void>` |
| Bridge manifests | IaC authors | `META-INF/desiredstate/bridges/*.yaml` | `NodeProvisioner` + `ActualStateAdapter` |

And for step primitives:

| Surface | Author | Discovery | Compile target |
|---------|--------|-----------|----------------|
| `@Plugin` records | Java developers | APT → `META-INF/yaml-plugins/` | `Action` + JSON Schema |
| Plugin YAML | Domain authors | `META-INF/desiredstate/plugins/*.yaml` | `PluginDescriptor` |

Each row targets a different author. Each row compiles to the same runtime type. The authoring surface is a user interface; the runtime is an execution engine. Keeping them separate means you can add a fourth surface — GraphQL schema introspection, Pulumi programs, Helm charts — without changing the planner, the graph compiler, or the reconciliation loop. The new surface just needs to produce `GoalDefinition` records, and the entire pipeline works.

That's the architectural bet this epic makes concrete. Not one surface to rule them all — one runtime that multiple surfaces compile into, each serving the author who knows their domain best.
