---
layout: post
title: "When the Graph Learns to Forget"
date: 2026-12-07
entry_type: note
subtype: diary
projects: [casehubio/casehub-desiredstate]
tags: [goal-framework, invalidation, causal-links, classical-planning]
---

# When the Graph Learns to Forget

The goal framework could plan. It could resolve capabilities, pick providers, even remember its choices across sessions. What it couldn't do was notice when those choices stopped making sense.

Change signal-number from one provider to another, and the downstream goals — registration, webhook setup, everything that depended on the old number — stayed green. The setup wizard said "done" while the infrastructure underneath had shifted. The framework had no concept of "this goal's output changed, so everything consuming that output needs re-evaluation."

This is an incremental graph problem. And it turned out to be a well-studied one.

## Causal Links, Not Just Dependency Edges

The existing `#@requires` annotation declared ordering — goal B runs after goal A. But it carried no information about *what* B uses from A. A `depends_on` in Terraform creates the same kind of edge: ordering without data flow. You can change a VPC's tags without forcing subnet recreation, because the subnet doesn't reference the tags.

The distinction that matters is between a dependency (ordering) and a causal link (data flow with impact classification). In classical planning, a causal link `A →(p)→ B` says "action A produces condition p that action B needs." If A's output changes, the link is threatened and B may need repair.

We needed three tiers:

- **Tier 1 — No cascade.** `#@requires(signal-cli-installed)`. Parent is a precondition gate. Restarting signal-cli doesn't un-register the number. The child's satisfied state is durable.
- **Tier 2 — Unconditional cascade.** Provider switch means tear down and rebuild. Any change to the parent's resolution invalidates the child.
- **Tier 3 — Programmatic check.** Picking a different number from the same provider. Same credentials, same API — maybe the new number is already registered. A runtime check decides.

![Causal link cascade showing three-tier invalidation model](images/goal-invalidation-cascade.svg)

## The Per-Value Insight

The original issue proposed a flag on the dependency edge: `structural: true|false|check`. But a flag on the edge can't distinguish which value change is destructive. If signal-number produces both `provider` and `number`, switching providers is destructive while changing numbers might not be.

The model that works is per-value. Each goal declares its outputs (`#@outputs(provider, number, credentials)`). Each consuming goal declares which outputs it uses and the impact of change per output (`consumes: {provider: DESTRUCTIVE, number: CHECK}`). The framework can then trace which specific value changed and determine the blast radius.

This is the same model Terraform uses internally. Each provider schema declares ForceNew per attribute — changing an instance's AMI forces replacement, changing its tags doesn't. The granularity is at the attribute level, not the resource level.

## The Dual-Loop Problem (and How It Dissolved)

The first design had the goal framework doing its own rollback and re-achievement. Claude's design review caught the fundamental issue: the DS reconciliation loop already does rollback (prune-before-grow) and re-provisioning with full fault handling, approval gating, and observability. Building a second repair mechanism at the goal level would duplicate all of that and create a coordination problem between two execution loops.

The question that forced a rethink: should the goal framework be a planning-only component that feeds the DS runtime, or a full lifecycle manager with its own detection/repair/reconciliation capabilities?

The answer came from thinking about where information lives. The goal framework understands causal links — which outputs flow along which edges, with what impact. The DS runtime understands execution — how to provision nodes, handle faults, manage approval gates. Neither needs to do the other's job.

![Unified execution architecture — detection at goal layer, repair at DS layer](images/unified-execution-architecture.svg)

The invalidation engine detects which goals are affected, clears their resolution state, and triggers re-planning via GoalResolver. The new graph is compiled and fed to `LifecycleManager.updateDesired()`. The DS reconciliation loop diffs old vs new, produces a transition plan, and executes it. One detection engine, one execution loop, no duplication.

## What Got Built

`GoalRequirement` gained a `consumes` field — each `Named` or `Capability` requirement now carries a list of `ConsumedOutput(outputName, ImpactKind)` entries. `GoalDefinition` gained `outputs`. `Resolution` gained `outputValues` for change detection. `ResolvedGoalGraph` replaced its lossy `Map<String, Set<String>>` dependency map with `List<GoalEdge>` — proper edge types that carry the full requirement including causal link data.

`GoalInvalidationEngine` walks the enriched graph forward from a changed goal, checking per-output impact. DESTRUCTIVE cascades immediately. CHECK delegates to a `GoalInvalidationCheck` SPI for domain-specific decisions. NONE is documented data flow with no invalidation effect.

The CDI wiring uses a `@Decorator` on `GoalResolutionStore` that fires `ResolutionChanged` events. A per-tenant observer serialises cascade processing, clears invalidated resolutions, and triggers re-planning — all with cascade suppression during the re-plan to prevent re-entrant loops.

The YAML surface now supports `#@outputs(provider, number)` and `#@requires(capability: signal-number, consumes: {provider: DESTRUCTIVE, number: CHECK})`. The annotation surface gained `@Outputs` and `@Consumes`. Both CDI and Spring runtime wiring are in place.

## What It Opens Up

The causal link data on the enriched graph edges is the foundation for plan repair. Right now, the invalidation engine detects what's broken and re-plans from scratch. The next step is SHOPFIXER-style minimal subtree repair — freeze the already-executed portion of the graph and re-plan only from the first broken node. The data structure is ready for it.

The same model maps to infrastructure provisioning. Terraform's provider schemas already declare ForceNew per attribute, which is exactly `ConsumedOutput(attrName, DESTRUCTIVE)`. The bridge adapter's schema discovery could auto-populate produces/consumes from the provider binary — invalidation-aware infrastructure management without manual edge annotation.
