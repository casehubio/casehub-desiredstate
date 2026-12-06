---
layout: post
title: "The Planner Remembers"
date: 2026-12-06
entry_type: note
subtype: diary
projects: [casehubio/casehub-desiredstate]
tags: [goal-system, spi, jpa, persistence, goap]
---

# The Planner Remembers

The goal system has had a blind spot since it was built. Every time the planner runs, it starts from scratch — no memory of what it resolved last time. If you have three SMS providers and the planner picked Twilio yesterday, it picks by priority again today. The user's choice doesn't stick.

That changes with `GoalResolutionStore`. The SPI landed in a prior session (#278) — a simple four-method interface in `goal-api` with an in-memory default. This session wired it into the planners and gave it durable persistence.

## Two planners, two biases

`GoalResolver` handles both the backward-chaining and GOAP paths in a single class. Each path needed the store in a different way.

**Backward chaining** resolves capabilities by walking the dependency graph. When it hits a `Capability` requirement, `resolveCapability()` picks a provider. The original logic: prefer a satisfied provider, otherwise take the highest priority. I added a new first step — check the store. If a provider has a resolution recorded against it, prefer it over both priority and satisfaction status. The store wins because it represents an explicit prior choice.

**GOAP** works differently. The A* planner sees all goals as actions with costs and picks the cheapest path. A previously resolved goal shouldn't be excluded — it should just be cheaper. `toGoapActionWithBias()` wraps the static `toGoapAction()` and applies a 10× cost reduction: `Math.max(0.1, cost * 0.1)`. The planner still considers alternatives, but the resolved goal has a strong gravitational pull.

![GoalResolutionStore wiring into the planner stack](images/goal-resolution-store-wiring.svg)

The constructor injection is optional — `GoalResolver()` with no arguments still works exactly as before. `null` store, empty store, absent store: all behave identically to the original code. The existing test suite (17 tests) passes untouched; five new tests in `ResolutionStorePreference` cover the store-aware paths.

## From memory to disk

`InMemoryGoalResolutionStore` is fine for tests and demos, but resolutions are lost on restart. The second piece of work followed the established `JpaFaultCountStore` pattern:

- `GoalResolutionEntity` in `persistence-jpa-common` — single PK on `goal_name`, columns for the `Resolution` record fields
- `JpaGoalResolutionStore` in `persistence-jpa` — `@ApplicationScoped`, displaces the in-memory default via CDI priority
- `SpringJpaGoalResolutionStore` in `persistence-spring-jpa` — constructor-injected `EntityManager`, same logic
- Flyway V4 migration creates `ds_goal_resolution`

Classpath activation means adding the persistence module automatically upgrades to durable storage. No configuration, no flags — the same pattern every other store in the runtime uses.

One thing bit during testing: JPA's persistence context caches entities across transactional boundaries within a request scope. The `clear()` method's `em.remove()` marked the entity as removed, but a subsequent `em.find()` in the same request scope still found the stale entry. The fix was straightforward — flush after remove — but the failure was invisible when tests ran in isolation and only appeared with test ordering. The `JpaFaultCountStore` doesn't hit this because its `getCount` returns 0 for both null and absent, masking the stale-cache read.

## What this opens up

The resolution store is wired but nothing writes to it yet. The connector setup UI — where a user picks Twilio over Numbrrs for SMS — needs to call `store.store()` with the user's choice. That's the other side of #278's design: `resolutionCandidates()` on `GoalRegistry` already exposes all providers with availability status, so the UI can enumerate options. The store closes the loop: enumerate, choose, remember.
