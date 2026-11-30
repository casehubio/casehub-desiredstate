---
layout: post
title: "Four Repos, One Goal Model"
date: 2026-11-30
entry_type: note
subtype: diary
projects: [casehubio/casehub-desiredstate, casehubio/engine, casehubio/connectors, casehubio/casehub-ops]
tags: [goal-model, cross-repo, CDI, YAML, forEach]
series: issue-249-goal-playbook-unification
---

# Four Repos, One Goal Model

The goal model started as ten modules inside desiredstate — core types, a backward-chaining planner, YAML and annotation parsers, adapter layers for DesiredStateGraph and playbook pre-flight. All designed to be consumed from outside, but until now, consumed by nobody.

Today we pushed it across four repo boundaries: engine, connectors, ops, and back into desiredstate itself. The interesting part wasn't the code — it was watching the same three-step pipeline (parse → plan → adapt) work identically in domains that have nothing in common.

## The CDI Displacement That Makes It Real

The engine repo already had `EngineGoalPlanner` — a GOAP A* implementation wrapping the engine's existing planner infrastructure, falling back to backward chaining for goals without cost/effect annotations. What it didn't have was a CDI annotation.

Adding `@ApplicationScoped` to the class is a one-line change. The consequence is not: when `goal-adapter` is on the classpath, the engine's GOAP planner silently displaces the default `BackwardChainingGoalPlanner` from `GoalRuntimeBeans`. No configuration, no feature flag, no conditional bean — just the `@DefaultBean` swap pattern that desiredstate uses everywhere.

The test that proves it matters more than the annotation:

```java
@QuarkusTest
class EngineGoalPlannerCdiTest {
    @Inject GoalPlanner goalPlanner;

    @Test
    void engineGoalPlannerDisplacesDefaultBean() {
        assertThat(goalPlanner).isInstanceOf(EngineGoalPlanner.class);
    }
}
```

If this test passes, the entire goal model — every YAML goal, every backward-chaining plan, every pre-flight sequence — upgrades to cost-optimised GOAP planning the moment a user adds the engine JAR to their classpath. If it doesn't, they get backward chaining. Both work. The user never makes a decision about it.

## Signal Setup as Goals

The connectors repo was the first real consumer. Signal's setup has a natural dependency chain: install signal-cli → start the daemon → verify an SMS provider exists → register the number. That's four goals with three dependency edges.

Each goal declares what it needs to be true (`satisfied-when`) and what to do if it isn't (`achieve`):

```yaml
goal: signal-cli-running
requires:
  - signal-cli-installed
satisfied-when:
  - health-check:
      url: http://localhost:7583/api/v1/rpc
achieve:
  - process:
      command: signal-cli
      args: [daemon, --tcp]
```

The backward-chaining planner resolves `signal-registered` into the correct four-goal sequence automatically. The `GoalPreFlightAdapter` converts unsatisfied goals into executable steps. The existing `ConnectorManifest` path — imperative playbooks — continues to work alongside it. Additive, not breaking.

![Goal model integration across four repos](images/goal-model-cross-repo.svg)

## Infrastructure Goals and forEach Cardinality

Ops pushed the model further. Infrastructure goals like VPC and web-server have the same parse → plan → adapt pipeline as connector goals, but with two additions.

First, `terraform-state` as a condition probe type — checking whether a Terraform resource exists and matches expectations. Same `satisfied-when` mechanism, different domain vocabulary.

Second, `forEach` cardinality. A web-server goal declared with `for-each: ${config.web-servers}` expands to N graph nodes at planning time — one per server instance. Each inherits the template's requirements, condition probes, and achieve actions. The VPC goal resolves once; the web-server goals each depend on it independently.

We added `forEach` as an optional field on `GoalDefinition` itself, not as parser-level sugar. The field parses, stores, and round-trips through the registry. Expansion happens at planning time, not parse time — a goal template stays a template until someone resolves it against actual configuration.

## What This Pattern Proves

The goal model is a foundation-tier abstraction that knows nothing about connectors, infrastructure, or engines. It knows about goals, requirements, condition probes, and achieve actions. Each domain contributes YAML files to `META-INF/desiredstate/goals/` and gets backward-chaining dependency resolution and pre-flight step generation without writing a planner.

The CDI displacement layer means the planning algorithm itself is pluggable — backward chaining by default, engine GOAP when available, something domain-specific if needed. Same `GoalPlanner` SPI, different classpath.

Three things surfaced that weren't in the original design: `capability-check` as a condition probe needs a capability registry SPI that doesn't exist yet. The `forEach` expansion needs a variable resolver to turn `${config.web-servers}` into actual values. And the ReconciliationLoop integration — feeding resolved goals through the full reconciliation pipeline — has a test gap that the existing end-to-end tests don't cover.
