---
layout: post
title: "Declare the Goal, Not the Steps"
date: 2026-12-01
entry_type: article
subtype: technical
projects: [casehubio/casehub-desiredstate, casehubio/engine, casehubio/connectors, casehubio/casehub-ops]
tags: [goal-model, playbooks, desired-state, backward-chaining, GOAP, condition-probes, declarative]
series: issue-249-goal-playbook-unification
---

# Declare the Goal, Not the Steps

A playbook that provisions a web service typically reads like a recipe: install the database, create the schema, deploy the application, configure DNS, run the health check. Five steps, fixed order, every time. It doesn't matter if the database is already running. It doesn't matter if the schema was created yesterday. The playbook runs all five steps because it doesn't know what's already true.

This is the fundamental problem with imperative playbooks. They encode *how* to reach a state but not *what* the state is. The author carries the dependency graph in their head: step 3 depends on step 2 because the app needs a schema, and step 2 depends on step 1 because schema creation needs a running database. That knowledge exists in the ordering, not in the declaration — which means the runtime can't reason about it.

![Imperative vs declarative playbooks](images/goal-planning-flow.svg)

Goals invert this. Instead of writing steps in sequence, a playbook author declares what each goal provides, what it requires, and how to check whether it's already satisfied. The planner resolves the dependency graph, evaluates current state against each goal's satisfaction conditions, and produces a plan containing only the unsatisfied goals in correct dependency order.

## What a Goal Looks Like

A goal definition in YAML is four declarations and nothing else:

```yaml
goal: schema-ready
requires:
  - db-running
provides:
  - database-schema
satisfied-when:
  - command-check:
      command: psql -c "SELECT 1 FROM migrations LIMIT 1"
achieve:
  - rest-request:
      url: ${spec.migrationEndpoint}
      method: POST
```

`requires` says this goal can't be attempted until `db-running` is satisfied. `provides` says what capability becomes available once it succeeds — other goals that require `database-schema` will find it. `satisfied-when` runs a condition probe against the actual environment and returns true or false. `achieve` is what to do if the probe returns false.

The planner never sees `achieve` unless the probe fails. If the database already has the right tables, `schema-ready` is satisfied, its dependency chain is never activated, and the plan skips it entirely.

## Condition Probes Are the Key

The difference between a goal system that works and one that's academic is the probe layer. A goal without a reliable `satisfied-when` check is just a step with extra metadata — the planner can't skip it because it can't verify the state.

Six condition probe types ship as `@Plugin` records, each a small operation that checks one fact about the environment:

- **`health-check`** — HTTP GET against an endpoint, expecting a status code. The simplest probe: is this service responding?
- **`command-check`** — Run a shell command, check the exit code. Covers anything you can verify from the command line: file existence, process status, package versions, database connectivity.
- **`port-check`** — TCP connect to a host and port. Faster than a health check when you just need to know whether something is listening.
- **`process-check`** — Verify a named process is running. For daemons, agents, and system services.
- **`file-check`** — Verify a file exists at a path. For configuration files, certificates, generated artifacts.
- **`config-check`** — Read a configuration value and compare it against an expected value. For drift detection on configuration state.

Each probe runs through the same `ConditionProbeEvaluator` → `PluginRegistry` → `CatalogStepRunner` path as any other step primitive. They're not special — they're `@Plugin` records that happen to return a boolean. A domain author can add their own: a `terraform-state` probe that checks Terraform state files, a `k8s-resource` probe that queries the Kubernetes API, a `queue-depth` probe that checks message backlogs.

The probe result feeds directly into `GoalStateEvaluator`, which the planner calls for each goal in the dependency graph. Satisfied goals are excluded from the plan. Their downstream dependents still appear if they themselves aren't satisfied — the planner evaluates each goal independently.

## Where This Changes the Game

The goal model is generic infrastructure. It doesn't know about databases, containers, IoT devices, or compliance frameworks. What makes it useful is what happens when domains plug in their own goals, probes, and achieve blocks.

![Goal-driven playbooks across domains](images/goal-domain-use-cases.svg)

### Cloud Infrastructure

A deployment playbook declares: "I need a running web service." That goal requires an application deployment, which requires a database with a schema, which requires a database server. Each has a probe: port-check for the database, command-check for the schema, health-check for the app, DNS resolution for the service endpoint.

First deployment: the planner finds everything unsatisfied, generates a four-step plan in dependency order. Routine re-run: the database and schema are already there, the planner generates a two-step plan (redeploy app, verify health). Post-incident with a crashed database: the planner detects the port-check failure, includes database recovery in the plan, and cascades through schema verification and app restart — but only if those are also down.

Same goal declaration, different plan every time, correct plan every time.

### IoT Fleet Operations

A fleet manager declares: "I need firmware v2.1 on all devices." The goal has a `for-each` over a device inventory CSV. For each device, the probe checks the current firmware version. The achieve block triggers an OTA update.

The first run updates all 500 devices. The next day, 3 devices were replaced and need updating. The planner evaluates all 500, finds 497 satisfied, generates a 3-device plan. No human had to figure out which devices were missed. No script had to diff the inventory against a state file. The goal definition didn't change — the state evaluation handles it.

The `for-each` expansion stamps goal instances from the CSV, each with its own probe evaluation. This isn't a loop in the traditional sense — it's N independent goals, each evaluated and planned separately. Device 42 failing its update doesn't block device 43.

### Data Pipeline Quality

A data pipeline declares three goals in a medallion chain: bronze data ingested, silver data validated, gold data enriched. Each has a quality probe — schema validation for silver, statistical distribution checks for gold. The achieve blocks run transformations.

Monday morning: everything runs. Wednesday afternoon: an upstream schema change breaks silver validation. The planner finds gold unsatisfied (downstream of silver), silver unsatisfied (schema mismatch), bronze satisfied (data arrived). Plan: re-validate with the new schema, re-transform to gold. Bronze ingestion — the expensive part — doesn't re-run because its probe still passes.

### Security and Compliance

A compliance playbook declares: "I need SOC2 compliance." That's a compound goal requiring encryption-at-rest, audit logging, access controls, and valid TLS certificates. Each sub-goal has a probe: config-check for encryption settings, command-check for log pipeline health, an API call for access audit, and cert-check for TLS expiry.

The compliance scan runs weekly. Most weeks, the plan is empty — everything is satisfied. When a certificate is 25 days from expiry, the cert-check probe triggers, and the achieve block renews it. The drift policy can exempt the certificate during maintenance windows: `DriftDecision.exempt(new ExemptionSpec(new RevertCondition.Never(), Map.of("reason", "maintenance window")))` — the reconciliation loop records the exemption and skips the renewal until the window closes.

This is where the goal model connects to the broader desired-state runtime. Goals produce `DesiredStateGraph` nodes via `GoalGraphCompiler`. Those nodes enter the reconciliation loop, which handles drift detection, fault escalation, and exemption lifecycle. A goal that drifts (certificate expiring) triggers the same machinery as any other node: `DriftPolicyEngine` evaluates whether to reconcile or exempt, `FaultPolicyEngine` escalates repeated failures, `ThresholdFaultPolicy` creates review nodes after threshold breaches. The goal author doesn't wire any of this — it's what the runtime does with every node.

### Disaster Recovery

The same goal declaration that handles routine deployments also handles disaster recovery — without modification. "I need a running web service" doesn't care whether it's a fresh deployment or a recovery. The planner evaluates current state: database survived? Skip it. Application crashed? Include it. DNS stale? Fix it.

The plan differs because the state differs, not because the declaration differs. A traditional disaster recovery runbook is a separate document, maintained separately, tested separately, and inevitably drifting from the deployment procedure it's supposed to mirror. With goals, they're the same thing. The recovery plan is the deployment plan minus whatever survived.

### Environment Promotion

The same goals work across environments with different probe targets. Staging checks `staging.internal:5432` for the database; production checks `prod.internal:5432`. The goal definition is identical. The spec fields — `${spec.host}`, `${spec.port}` — resolve differently per environment through the `SpecVariableSource` chain.

Promote to staging: the planner evaluates staging state, finds the database running but the app not deployed, generates a partial plan. Promote to production: everything's already there, plan is empty. Same goals, different environments, correct plan each time.

## The Planner Trade-off

Two planners exist. `BackwardChainingGoalPlanner` is the default — it starts from the requested goal, walks backward through requirements, and builds a dependency-ordered plan. It's deterministic and comprehensible: the plan it produces matches what a human would write by reading the goal YAML.

`EngineGoalPlanner` is the GOAP variant — an A* search over goal metadata (`cost`, `benefit`, `effect` fields in the goal's `metadata` map). It activates via CDI classpath displacement: add `goal-adapter` to your dependencies and backward chaining silently upgrades to cost-optimised planning. The same goal definitions work with both — GOAP metadata is optional. Goals without it fall back to backward chaining within the same planning session.

The trade-off is legibility. Backward chaining produces plans that read like the dependency graph — predictable and auditable. GOAP produces plans optimised for a cost function — potentially shorter or cheaper, but harder to predict. For most domains, backward chaining is what you want. GOAP matters when goals have meaningfully different costs and the planner can save work by choosing between alternative paths to the same capability.

## What the Author Writes

A domain playbook author writes goal YAML files, drops them in `META-INF/desiredstate/goals/`, and they're discovered at startup. No Java code required for the common case. The goal model, the planner, the probe evaluator, the graph compiler, the reconciliation loop — all of it is infrastructure. The domain contribution is the declaration: what does "done" look like, what does it depend on, how do you check, and what do you do if it's not there.

That's the shift this epic made real. The runtime was already generic. The surfaces — annotations, YAML, TypeScript DSL, bridge manifests — were already pluggable. What was missing was the planning layer that lets a playbook author think in outcomes instead of procedures. Goals are that layer.
