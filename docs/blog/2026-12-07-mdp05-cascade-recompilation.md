---
layout: post
title: "When One Domain Changes, the Others Need to Know"
date: 2026-12-07
entry_type: note
subtype: diary
projects: [casehubio/casehub-desiredstate]
tags: [composition, cascade, recompilation, cross-domain]
series: issue-141-cascade-recompilation
---

# When One Domain Changes, the Others Need to Know

The cross-domain composition engine has had a gap since it was built. When a domain's `SituationRecompiler` fires and the resulting graph changes the domain's provides set, downstream domains don't know. Their `requires` might reference types that no longer exist. The composed graph carries on with stale assumptions.

The original spec for cross-domain orchestration (#140) acknowledged this explicitly: "fail fast with descriptive error. Cascade recompilation is tracked in #141." That was nine months ago. Today we closed #141.

## The provides-set problem

Each domain in the composition engine declares what `NodeType`s it provides and what it requires. Infra provides `k8s-namespace`, deploy requires it and provides `agent`, compliance requires `agent`. Topological ordering ensures they compose correctly.

But a `SituationRecompiler` can change a domain's graph at runtime. If infra's recompiler fires in response to a situation and the new graph no longer contains any `k8s-namespace` nodes, the composition engine silently carries on. Deploy's graph still assumes namespaces exist. The composed graph has broken cross-domain edges pointing at nodes that were removed.

The fix has two parts: detect the change, then give downstream domains a chance to adapt.

## Detection: graph is ground truth

After any recompilation, we extract the actual `NodeType`s from the domain's graph nodes and compare against the previously tracked effective provides. The difference — added types and removed types — becomes a `ProvidesChange` record.

The key insight: compare against the per-tenant effective provides, not the static `DomainRegistration.provides()`. A domain's effective provides can drift from its declaration after recompilation. `TenantCompositionState` now tracks this per domain.

## Cascade: a new SPI for adaptation

Domains opt into cascade handling by providing a `CascadeRecompiler` on their `DomainRegistration`. When an upstream domain's provides set changes, the engine walks the topological order and invokes each affected domain's recompiler with a `CascadeContext` carrying the upstream changes.

The cascade is transitive. If deploy's recompiler also changes its provides, the cascade continues to compliance. But it terminates naturally when a domain's recompilation doesn't change its own provides — the common case.

![Cascade recompilation flow](images/cascade-recompilation-flow.svg)

Domains without a `CascadeRecompiler` get the original fail-fast behaviour. If their `requires` are broken and no other domain provides the type, the engine throws with a descriptive error naming the domain, the missing type, and what to do about it.

## Diamond convergence

The hardest case: domain D depends on both B and C, and both change their provides because upstream A changed. The cascade must deliver the aggregated changes to D — not just whichever path the iterator reaches first.

The pending map uses `Map<DomainId, Map<DomainId, ProvidesChange>>` to accumulate upstream changes. D's `CascadeContext` receives the union of all upstream additions and removals intersected with its requires, plus per-upstream detail for cases where the adaptation logic depends on which specific upstream changed.

## Phase advancement

Lifecycle domains with multi-phase `CompilationResult`s present a subtler trigger. Phase 0 might provide `{NS}`, phase 1 provides `{NS, MONITOR}`. When the domain advances to phase 1, `MONITOR` appears — and downstream domains requiring `MONITOR` need to know.

`onReconciliationCycleCompleted` now iterates in topological order (fixing a pre-existing arbitrary-order iteration), detects provides changes after each phase advancement, and cascades to affected domains.

## Atomicity

The entire cascade runs inside the existing `recomposeLock`. If any step fails — a cascade recompiler throws, a fail-fast fires, a duplicate-provider conflict is detected — `tenantStates.put()` is never reached. The trigger domain's recompilation is also discarded. The composed graph is always consistent: either all domains agree on the new state, or nothing changes.

This is an intentional safety property. A downstream domain that can't handle an upstream change effectively vetoes the upstream change itself.

## What's next

The cascade mechanism is in place but the full integration path (#300) still needs wiring — `SituationRecompilerDispatchCore` currently bypasses the composition engine entirely for the CDI event path. The cascade algorithm is correct and tested, but it only fires when callers route through `handleReplan()`. Closing that gap will make cascade live for all situation-triggered recompilations.
