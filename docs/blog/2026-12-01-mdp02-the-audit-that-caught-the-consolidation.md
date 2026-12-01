---
layout: post
title: "The Audit That Caught the Consolidation"
date: 2026-12-01
entry_type: note
subtype: diary
projects: [casehubio/casehub-desiredstate]
tags: [quality, branch-audit, testing, consolidation]
series: issue-249-goal-playbook-unification
---

# The Audit That Caught the Consolidation

*Continues from [Stop Maintaining Your Own Step Parser](2026-12-01-mdp01-stop-maintaining-your-own-step-parser.md).*

The goal/playbook unification branch had grown to 22 commits across 91 files — +3622 lines added, 900 removed. Five issues landed: the goal model foundation (#247–#252), plugin YAML consolidation (#255), and a ReconciliationLoop integration test (#256). Before closing, I wanted a proper audit. Not a per-commit code review — those had already happened — but a holistic branch-level read across four dimensions: conformance, coherence, structure, and robustness.

![Branch audit findings across four dimensions](images/branch-audit-findings.svg)

## What the audit found

Structure and robustness came back clean. The module decomposition mirrors the existing codebase patterns — core types, framework-neutral algorithms, CDI wiring, Spring auto-config — and the defensive coding is solid: `ConcurrentHashMap` for the CDI-scoped registry, `List.copyOf` and `Set.copyOf` throughout GoalDefinition, circular dependency detection with clear error messages.

Conformance and coherence had the findings. The interesting ones form a pattern.

## The consolidation that didn't consolidate

Issue #255 was about eliminating duplication. The spec identified `buildResolver()` duplicated between provisioner and adapter, extracted it into `SpecVariableSource` and `AuthVariableSource`. It identified manual primitive registration, replaced it with `@Plugin` records and APT code generation. Clean work, well-executed.

But the same branch introduced new duplication in the goal model runtime. `GoalRuntimeBeans` (Quarkus CDI) and `GoalAutoConfiguration` (Spring) each contain identical `discoverGoalResourcePaths()` methods — 24 lines of classpath scanning logic copy-pasted between frameworks. Meanwhile, `GoalDiscovery.discover(ClassLoader)` exists as the natural home for this code, with an empty method body waiting to be filled.

This is the exact pattern #255 was built to eliminate. The fix is the same: move the scanning into the framework-neutral class, have both runtimes delegate. But the gap passed through multiple commit reviews without being noticed, because per-commit reviews see the commit, not the branch. Each commit was internally consistent. The duplication only becomes visible when you read the whole branch as a single unit.

## The behavioral test gap

The other significant finding: #255 deleted 22 behavioral tests when converting domain primitives from `Primitive` classes to `@Plugin` records. `CompareStatePrimitiveTest` had 6 tests covering present/absent mapping, drift detection, null handling. `JsonExtractPrimitiveTest` had 8 tests for path extraction and error cases. `GraphqlCallPrimitiveTest` and `ApprovalGatePrimitiveTest` added another 8.

The replacement `PluginRecordTest` has 4 tests — one per primitive — checking only that the `@Plugin` record auto-registers in the plugin registry. That's an existence check, not a behavioral test. A reader learns "these primitives exist" but not "here's what they do."

The calling convention changed (record construction + `@Execute` vs `Map` params + `Action.execute`), so the old tests couldn't be preserved verbatim. But equivalent behavioral tests through the new APT binder path were never written. Net loss: 18 tests that verified what the code actually does.

## Per-commit reviews miss branch-level drift

Both findings have the same root cause: per-commit review catches local problems — wrong types, missing null checks, thread safety — but doesn't see the branch as a whole. A commit that adds `discoverGoalResourcePaths()` to `GoalRuntimeBeans` looks fine in isolation. The duplication only appears when you also read `GoalAutoConfiguration` from a different commit. A commit that deletes `CompareStatePrimitiveTest` and adds `PluginRecordTest` looks like a migration. The coverage gap only shows when you count what went in versus what came out.

Branch-level audit at the lifecycle gate — after all commits are in, before the branch closes — is the right checkpoint for this class of problem. It's not a replacement for per-commit review. It's a different lens: conformance (did we build what we said?), coherence (does the branch hold together?), structure (are the boundaries right?), robustness (what could go wrong?).

Five follow-up issues filed: #258 (restore plugin behavioral tests), #259 (consolidate GoalDiscovery scanning), #260 (documentation freshness), #261 (tutorial-grade test suite for goal/core), #262 (Spring schema parity). None critical. The architecture is sound. But the audit caught drift that would have been invisible at any other checkpoint.
