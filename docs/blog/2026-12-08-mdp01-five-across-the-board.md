---
layout: post
title: "Five Across the Board"
date: 2026-12-08
entry_type: note
subtype: diary
projects: [casehubio/casehub-desiredstate]
tags: [goal-planner, composition, cdi, cleanup]
---

# Five Across the Board

Five issues cleared in one session, each in a different subsystem. The kind of day where the queue gets shorter without getting deeper — cleanup, a new capability, a migration, a test gap, and a bug that code review caught before it shipped.

## Dead code removal (#305)

The GOAP consolidation (#274) unified planning into `GoalResolver` but left behind a skeleton directory at `goal/planner-goap/` — no `pom.xml`, no production code, just an orphan test file referencing a class that no longer exists. Deleted the directory and removed the phantom module descriptions from CLAUDE.md. The kind of thing that sits there forever if nobody looks.

## Adaptive planning (#304)

`PlanningMode.ADAPTIVE` is the gap left when GOAP planning was ported from engine into desiredstate. The current `GoalResolver` plans once and executes the full sequence. If a goal's achievement changes the world state — a cheaper provider becomes available, a capability appears that wasn't there before — the plan doesn't adapt.

The design keeps replanning out of the planner itself. `GoalPlanner.plan()` stays a pure function. The adaptation lives in two execution-layer components:

- **`AdaptiveReplanningListener`** — a `GlobalReconciliationListener` in the desired-state path. After each reconciliation cycle, it checks whether any goal node newly became PRESENT. If so, it re-plans via `GoalPlanner` and, if the new plan produces a different graph, swaps it via the lifecycle manager.

- **`GoalPreFlightAdapter.adaptRoots()`** — in the playbook path. Returns steps only for root goals (those with no unsatisfied dependencies), so callers can build an execute-replan-execute loop.

The planner doesn't know about modes. The adapters don't know about each other. Each path handles adaptation in the way natural to its execution model.

## Wrong-repo migration (#284)

The json-rpc Unix domain socket issue was filed against desiredstate, but `JsonRpcPlugin` lives in platform's `yaml-step-runtime`. Migrated it to platform#1073 and closed the desiredstate issue. Sometimes the most productive thing is pointing an issue at the right repo.

## CDI request context proof (#212)

The `schedulerContextRunner` fix from #210 activates CDI request context on reconciliation scheduler threads, so `@Transactional` JPA methods work. The fix had no integration test proving it.

The new test in `persistence-jpa/` wires a `ReconciliationLoop` with the CDI context runner and a `JpaReconciliationStateStore`, then verifies that graph persistence succeeds on a scheduler thread. If the context runner were missing, the store would throw `ContextNotActiveException` — the exact bug #210 fixed.

## Composed-mode dispatch (#300)

The most interesting one. `SituationRecompilerDispatchCore` calls `SituationRecompilerEngine.recompile()` directly and feeds the result to `lifecycleManager.updateDesired()`. In single-domain mode, this is correct. In composed mode, it corrupts the graph — the domain fragment replaces the composed graph, losing every other domain's nodes.

The fix injects `CrossDomainCompositionEngine` as optional. When composition is active, situation-triggered recompilations delegate to `engine.handleReplan()`, which handles domain-scoped graph isolation, provides-change detection, and cascade.

But the fix had its own bug. Code review caught it: `applyResult()` was still passing the domain fragment to `lifecycleManager.updateDesired()` even after delegation. The composition engine had updated its internal `tenantStates`, but the lifecycle manager received only the domain result — the same class of graph corruption, just on a different path.

The fix: when composition is active, `applyResult()` calls `compositionEngine.recompose()` to rebuild the full graph from updated tenant state before handing it to the lifecycle manager.

![Situation recompilation before and after the fix](images/composed-replan-before-after.svg)

The left side shows the bug: the domain fragment goes straight to `updateDesired()`, losing Domain B. The right side shows the fix: `handleReplan` delegates to the composition engine, which recomposes the full graph before the update.

This is the pattern that makes composition tricky — every caller that touches the desired-state graph has to be composition-aware, or it corrupts the composed graph by writing back a fragment. `SituationRecompilerDispatchCore` was the last direct caller that hadn't been updated. The `handleDrain()` and `RESOLVED` paths still bypass composition, but those are separate scope decisions, not bugs in this change.
