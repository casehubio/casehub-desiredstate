---
layout: post
title: "Closing the Last Composition Gap"
date: 2026-12-09
entry_type: note
subtype: diary
projects: [casehubio/casehub-desiredstate]
tags: [composition, situation-recompiler, domain-isolation, cascade]
---

# Closing the Last Composition Gap

The composition engine had a blind spot. When a situation triggered recompilation in composed mode, `handleReplan()` correctly scoped each domain recompiler to its own graph, updated tenant state, and fired cascade detection. But when that same situation resolved — the other half of the lifecycle — the RESOLVED path skipped all of it. The recompiler saw the full composed graph, tenant state was never updated, and no cascade fired.

This is the kind of bug that hides for a while. Situation resolution is the less-travelled path — most domains don't override `situationResolved()` at all, and in single-domain mode the distinction doesn't matter. It surfaces only in composed multi-domain deployments where one domain's resolution changes its provides set, and a downstream domain needed to know about it.

## The gap

`SituationRecompilerDispatchCore` had two code paths for situation events. TRIGGERED delegated to `compositionEngine.handleReplan()`, which iterated domain-scoped recompilers with their own graph fragments, then ran provides-change detection and cascade. RESOLVED called `engine.situationResolved()` directly — passing the full composed graph, bypassing the composition engine entirely.

The same gap existed in `handleDrain()`, which processes queued situations after stabilisation windows expire. The Recompile branch had the composition check; the Resolved branch didn't.

![Before and after: the RESOLVED path composition gap](images/resolved-path-composition-gap.svg)

## The fix

We added `handleResolved()` to `CrossDomainCompositionEngine`, mirroring `handleReplan()` structurally. It acquires the recompose lock, iterates domain recompilers in priority order, passes each its own domain graph, and on first match: updates the domain's phase state, recalculates effective provides, runs provides-change detection, and triggers cascade recompilation if the provides set changed. The tenant state is written inside the lock before returning.

Both RESOLVED branches in `SituationRecompilerDispatchCore` — `handleSituationChange()` and `handleDrain()` — now check `isComposedMode()` and delegate to `handleResolved()` when active. The existing `applyResult()` method already handles composed mode correctly: it recomposes from the updated tenant state, so no changes were needed there.

## Two issues, one commit

Issue #301 tracked cascade detection for the `situationResolved()` path as a separate concern from #307's composition awareness. In practice they're the same fix — `handleResolved()` includes cascade detection because it mirrors `handleReplan()`, which already had it. Both issues land in a single commit on the same branch.

This closes out the composition-awareness gaps opened by the original multi-domain work. The TRIGGERED path was fixed by #300, `handleDrain()` by #306, and now RESOLVED by #307. Every situation lifecycle path that touches the graph now routes through the composition engine in composed mode.
