---
layout: post
title: "When Goals Learn to Undo"
date: 2026-12-07
entry_type: note
subtype: diary
projects: [casehubio/casehub-desiredstate]
tags: [goals, rollback, invalidation, spring, cdi]
series: issue-282-declarative-rollback
---

# When Goals Learn to Undo

The invalidation engine from #281 knows *which* goals to invalidate when an upstream resolution changes. It cascade-walks the dependency graph, clears the stale resolutions, and replans. What it couldn't do was clean up after itself. If a goal had registered a phone number with signal-cli, and the user switched to a different number, the old registration just... stayed there. The framework detected the change, removed the old graph nodes, but the side effect persisted in the real world.

That gap closed today. Goals now declare their cleanup in the same YAML that declares their setup:

```yaml
achieve:
  - json-rpc:
      method: register
      params: { account: "${var.number}" }
rollback:
  - json-rpc:
      method: unregister
      params: { account: "${var.number}" }
```

The `rollback:` block follows the same step pipeline as `achieve:` — identical parsing, identical `Walker.resolve()` resolution, identical `ResolvedStep` types. A `GoalNodeProvisioner` executes achieve steps on provision and rollback steps on deprovision. Best-effort semantics: if the unregister fails, deprovision still succeeds. The rollback is cleanup, not a critical path.

## The timing trap

The interesting design problem wasn't the YAML surface — that was mechanical. It was variable resolution.

Rollback steps need the *old* values to know what to undo. `${var.number}` in the rollback block must resolve to the number that was registered before the change, not the new one. The obvious approach: read old output values from `GoalResolutionStore` at deprovision time.

That doesn't work. I traced the invalidation flow and found the race: the `GoalInvalidationObserver` clears resolutions from the store *before* replanning. By the time the reconciliation loop deprovisioning the old nodes, the store is empty. The old values are gone.

![Goal rollback flow — timing trap and solution](images/goal-rollback-flow.svg)

The fix was to embed the old output values into the graph node itself. `GoalGraphCompiler` now reads the resolution store at compile time and freezes the outputs into `GoalNodeSpec.resolvedOutputs()`. The provisioner reads from the spec, never from the store. The values travel with the node through the entire lifecycle — compile, plan, deprovision — independent of when the store gets cleared.

This is a pattern worth noting. Any system where "detect change" and "clean up old state" are separated by an async boundary has the same trap. The detector clears the evidence before the cleaner arrives. Embedding state at detection time — snapshotting what will be needed later — is the general solution.

## Spring parity

The session also landed #283: Spring equivalents for the CDI invalidation wiring. `ResolutionChangeDecorator` (CDI `@Decorator`) became `ResolutionChangeStoreBeanPostProcessor` — it wraps whatever `GoalResolutionStore` bean exists with change detection and publishes `ResolutionChanged` events via Spring's `ApplicationEventPublisher`. `GoalInvalidationObserver` (CDI `@Observes`) became `SpringGoalInvalidationObserver` with `@EventListener`. Same per-tenant cascade context, same single-threaded executor serialisation.

The `ResolutionChanged` record moved from `goal/runtime` (CDI-only) to `goal/core` (shared). Both CDI and Spring import from the same place. `GoalNodeProvisioner` similarly lives in `goal/adapter-ds` — framework-neutral, wired by both CDI `GoalRuntimeBeans` and Spring `GoalAutoConfiguration` via their respective optional-injection patterns (`Instance<StepRunner>` vs `ObjectProvider<StepRunner>`).

Goals are now fully self-contained across both frameworks: parse from YAML, compile to desired-state graph, provision with achieve steps, deprovision with rollback steps, and invalidate when upstream resolutions change. The whole lifecycle works from a single YAML file.
