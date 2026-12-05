---
layout: post
title: "Tests That Teach"
date: 2026-12-05
entry_type: note
subtype: diary
projects: [casehubio/casehub-desiredstate]
tags: [goap, testing, documentation, goal-system]
---

# Tests That Teach

The GOAP planner tests moved into desiredstate during the consolidation (#274) and survived the unification (#276) intact. Forty tests across five files, all green, all verifying the right behaviour. The problem wasn't correctness — it was legibility. An engineer opening `GoapPlannerTest` for the first time would see `a1`, `a2`, `x`, `y`, assertions with no explanatory messages, and no hint of what concept each test was actually demonstrating.

These tests were written for TDD. They did their job during development. But the goal system is new to most engineers, and these tests are the first thing someone reads when trying to understand how GOAP planning works. They should answer questions, not just pass.

## What changed

I restructured the 40 tests from five class-per-type files into five themed suites, each using a relatable domain that makes the planning concept concrete.

![GOAP test restructure — class-per-type to themed learning suites](images/goap-test-restructure.svg)

The world state tests use a kitchen domain — ingredients that are ready, water that's boiled, ovens whose status is unknown. Ternary logic (TRUE/FALSE/UNKNOWN) becomes intuitive when you think about it as "I know the water is boiled, I know the vegetables are raw, and I haven't checked the oven yet."

The action tests stay in the kitchen — brewing tea requires boiled water (hard precondition), cooking dinner is nicer with music playing (soft precondition), and catering a meal costs more for a large party (dynamic cost function).

Planning fundamentals shift to a build pipeline — compile, test, package, deploy. Dependency chains are obvious: you can't test before compiling. Compound goals are natural: you need both compiled and linted.

Optimisation uses travel planning. Backward pruning becomes "don't consider booking a hotel when you just need transport." Forward simulation becomes "if you're already at the station, skip walking there." Soft preconditions become "driving with GPS is preferred but not required."

Configuration uses deployment safety — blacklisting `deploy-to-prod-directly` even though it's the cheapest path, iteration ceilings preventing runaway searches.

## What makes them teach

Three things beyond domain names.

**Method names are sentences.** `plan_chains_dependencies` became `planner_chains_actions_when_goal_requires_multiple_state_transitions`. A developer scanning the test list reads a description of the system's behaviour, not a terse label.

**Assertions explain why.** Every `assertThat` carries an `as()` message:

```java
assertThat(kitchen.satisfies("oven-status"))
    .as("UNKNOWN means we haven't checked"
        + " — treated as not satisfied for safety")
    .isFalse();
```

The message isn't restating the assertion — it's explaining the design decision. Why is UNKNOWN treated as not satisfied? Because it's the safe default. That's the kind of reasoning that lives in someone's head and dies when they leave the team.

**Each class has a reading order.** `@Nested` groups progress from simple to complex within each theme, and `package-info.java` documents the suggested path: start with world state and conditions, then actions, then planning, then optimisation, then configuration. A developer new to the GOAP planner follows this path and builds understanding incrementally.

## The broader question

This work is specifically about the GOAP planner internals — the low-level A* search, world state, actions. The goal-level resolver (`GoalResolverTest`) was already well-structured with themed sections, real-world names (Signal, Twilio/SMS), and descriptive assertions. It didn't need restructuring, which raises an interesting observation: the resolver tests were written later, after the convention had been established. Convention drift happens fastest in the oldest code — the tests that were ported from engine predated the standard.

The question for the rest of the test suite is whether this pattern should propagate. Not every test file needs kitchen metaphors. But every test file benefits from method names that read as behaviour descriptions and assertions that explain the design reasoning behind the expected value.
