---
layout: post
title: "The Rollback That Always Succeeded"
date: 2026-12-07
entry_type: note
subtype: diary
projects: [casehubio/casehub-desiredstate]
tags: [rollback, hardening, lifecycle, observability, retry, crash-recovery, fencing]
series: issue-285-harden-rollback-execution
---

# The Rollback That Always Succeeded

The declarative rollback feature landed last session. Goals can declare rollback steps. When a goal is deprovisioned, those steps run. The planner resolves outputs, the provisioner executes them, the system moves on.

Except it doesn't. Not honestly.

`GoalNodeProvisioner.deprovision()` wrapped every rollback step in a try/catch that logged a warning and returned `DeprovisionResult.Success()`. Every time. The rollback could fail completely — network error, step logic bug, exception from the step runner — and the runtime would report success. The reconciliation loop would mark the node as absent. The operator would see a clean graph. The actual state would be wrong.

This is the worst kind of bug: the system lies about what happened.

## The audit

I went through the rollback path end to end. Eight gaps. The critical one was the silent failure swallowing, but the others were just as telling:

- No rollback-specific lifecycle states. Operators couldn't distinguish "being rolled back" from "being deprovisioned" from "deprovision failed."
- No per-step events. If a rollback has three steps and step two fails, the only event was "rollback initiated." No visibility into what actually happened.
- No idempotency contract on `deprovision()`. The runtime might re-execute after crashes or retries, but nothing in the SPI said that had to be safe.
- No retry. A transient network failure during rollback meant permanent failure. One shot, no backoff, no timeout.
- No crash recovery. `rollbackInProgress` was a volatile boolean — lost on JVM restart. The next cycle would run a normal reconciliation instead of resuming the rollback, losing the rollback context metadata.
- No fencing between provision and rollback. A concurrent reconciliation could provision against an old graph while rollback swapped the desired state underneath.
- No manual resolution. When rollback failed, the node sat in a failed state with no operator escape hatch.

![Rollback execution path — before vs after](images/rollback-hardening-before-after.svg)

## The fix

The critical fix was two lines of real logic: check the `Result` from `stepRunner.run()`, and return `Failed` instead of `Success` when it's not a success. The existing test — `deprovision_succeedsEvenWhenRollbackFails` — explicitly documented the broken behaviour. That test name alone tells the story.

With failure propagation working, the rest could build on honest results.

**Rollback-specific lifecycle states.** `ROLLING_BACK` and `ROLLBACK_FAILED` join the `NodeLifecycleState` enum. `StatefulNodeProvisioner` uses `ROLLING_BACK` instead of `DEPROVISIONING` when the lifecycle definition includes rollback transitions. The key difference from normal deprovision: failure transitions to `ROLLBACK_FAILED`, which allows retry back to `ROLLING_BACK`. Normal deprovision failure gets stuck in `DEPROVISIONING` with no recovery path.

**Per-step execution and events.** `GoalNodeProvisioner` no longer wraps rollback steps in a single `BlockStep`. Each step runs individually through a `RollbackStepCallback` that reports step index, type, success, error, and duration. `ROLLBACK_STEP_SUCCEEDED` and `ROLLBACK_STEP_FAILED` event types with `RollbackStepEventData` carry the per-step outcomes.

**Idempotency contract.** `NodeProvisioner.deprovision()` now documents the contract: calling deprovision multiple times for the same node must be safe. `DeprovisionContractTest` in the testing module follows the `BridgeProviderContractTest` TCK pattern — domain provisioner implementations extend it with their own fixtures.

**Retry with exponential backoff.** `RollbackRetryPolicy` carries maxRetries, initialBackoff, multiplier, maxBackoff, and stepTimeout. `NodeStepExecutor` wraps the deprovision call in a retry loop. Per-step timeout via `CompletableFuture` on a dedicated virtual thread executor.

## Crash recovery

The volatile boolean was the simplest problem to describe and the most dangerous to leave unfixed. If the JVM restarts mid-rollback, the `PlanContext.Rollback` metadata is lost. The next reconciliation cycle runs as a normal cycle — approval policies that should have known this was a rollback don't, events that should carry a rollback ID don't, and the checkpoint store has no record of what was happening.

`RollbackCheckpointStore` is a new SPI following the `FaultCountStore` / `ExemptionStore` pattern. `rollback()` saves a `RollbackCheckpoint` before swapping the graph. `TenantLoop.start()` checks for a persisted checkpoint and restores `PlanContext.Rollback` with a crash-recovery annotation. After reconciliation consumes the rollback context, the checkpoint is cleared.

The code review caught an edge case: when the rollback produces an empty transition plan (actual state already matches the rolled-back graph), the original code returned early without consuming `pendingContext` or clearing the checkpoint. The checkpoint would leak in the store indefinitely.

## Fencing

The volatile boolean prevented new reconciliation cycles from starting during the graph swap, but it didn't wait for in-flight execution. A provision step could be running on the scheduler thread while `rollback()` swapped the desired graph on the API thread. The provision would complete against the old graph, the next cycle would see the new graph, and the system would oscillate.

We replaced `rollbackInProgress` with a per-tenant `ReentrantLock`. `reconcile()` and `reconcileTypes()` use `tryLock()` — if rollback holds the lock, the cycle is skipped. `rollback()` uses `lock()` — it blocks until any in-flight reconciliation completes, then swaps the graph while holding the lock. The state machine CAS in `StatefulNodeProvisioner` provides per-node fencing; the `ReentrantLock` provides per-tenant serialisation.

![Provision-vs-rollback fencing and crash recovery](images/rollback-fencing-crash-recovery.svg)

## Manual resolution

When rollback fails and retry is exhausted, the node sits in `ROLLBACK_FAILED`. Before this work, there was no way out. The operator cleaned up by hand, the system kept retrying, and nothing changed.

`ReconciliationLoop.resolveRollbackFailure()` takes a tenant, node, resolution type, and operator identity. Three resolution types: `MANUALLY_RESOLVED` and `FORCE_ABSENT` remove the node from the desired graph — the operator handled it, stop trying. `SKIP_CLEANUP` leaves the node in the graph and stops the rollback — the operator decided it's fine as-is. Each resolution emits a `ROLLBACK_MANUALLY_RESOLVED` CloudEvent with the operator identity and timestamp for audit trail compliance.

## What's open

The epic is structurally complete — all eight issues are implemented and the full build passes. Two follow-up issues surfaced from the code review: `SKIP_CLEANUP` should reset fault counts for the resolved node (needs `FaultCountStore` integration into the resolution path), and `rollbackNode()` doesn't acquire the reconcile lock the way `rollback()` does. Both are filed and queued.

The hardening work was always about one thing: making the system tell the truth about rollback outcomes. It does now. Failures are visible, retryable, observable, and recoverable. Operators can tell the difference between "rolling back", "rolled back", and "rollback failed — here's what to do about it."
