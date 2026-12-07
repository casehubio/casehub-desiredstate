---
layout: post
title: "The Rollback That Always Succeeded"
date: 2026-12-07
entry_type: note
subtype: diary
projects: [casehubio/casehub-desiredstate]
tags: [rollback, hardening, lifecycle, observability, retry]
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

![Rollback execution path — before vs after](images/rollback-hardening-before-after.svg)

## The fix

The critical fix was two lines of real logic: check the `Result` from `stepRunner.run()`, and return `Failed` instead of `Success` when it's not a success. The existing test — `deprovision_succeedsEvenWhenRollbackFails` — explicitly documented the broken behaviour. That test name alone tells the story.

With failure propagation working, the rest could build on honest results.

**Rollback-specific lifecycle states.** `ROLLING_BACK` and `ROLLBACK_FAILED` join the `NodeLifecycleState` enum. `StatefulNodeProvisioner` uses `ROLLING_BACK` instead of `DEPROVISIONING` when the lifecycle definition includes rollback transitions. The key difference from normal deprovision: failure transitions to `ROLLBACK_FAILED`, which allows retry back to `ROLLING_BACK`. Normal deprovision failure gets stuck in `DEPROVISIONING` with no recovery path.

**Per-step execution and events.** `GoalNodeProvisioner` no longer wraps rollback steps in a single `BlockStep`. Each step runs individually through a `RollbackStepCallback` that reports step index, type, success, error, and duration. `ROLLBACK_STEP_SUCCEEDED` and `ROLLBACK_STEP_FAILED` event types with `RollbackStepEventData` carry the per-step outcomes. The CDI wiring for the callback is left for the domain layer — the provisioner stays framework-neutral.

**Idempotency contract.** `NodeProvisioner.deprovision()` now documents the contract: calling deprovision multiple times for the same node must be safe. `DeprovisionContractTest` in the testing module follows the `BridgeProviderContractTest` TCK pattern — domain provisioner implementations extend it with their own fixtures.

**Retry with exponential backoff.** `RollbackRetryPolicy` carries maxRetries, initialBackoff, multiplier, maxBackoff, and stepTimeout. `NodeStepExecutor` wraps the deprovision call in a retry loop. Per-step timeout via `CompletableFuture` on a dedicated virtual thread executor — the code review caught an earlier version that used `ForkJoinPool.commonPool()`, which under load would have stolen threads from unrelated work.

## What's left

Three issues remain in the epic: persisting rollback-in-progress state for crash recovery, provision-vs-rollback fencing to prevent interleaving, and a manual resolution API for rollback-failed goals. Each has design unknowns that benefit from fresh context.

The critical path is covered. Rollback failures are visible, retryable, and observable. Operators can tell the difference between "rolling back" and "done." The system no longer lies about what happened.
