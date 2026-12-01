---
layout: post
title: "The Annotations Nobody Could See"
date: 2026-12-01
entry_type: note
subtype: diary
projects: [casehubio/casehub-desiredstate, casehubio/platform]
tags: [annotations, Walker, GOAP, platform, design]
series: issue-263-annotation-cross-surface-vocab
---

# The Annotations Nobody Could See

Platform has had a `#@` annotation system since the playbook infrastructure went in. `AnnotationExtractor` pre-parses YAML comments, `AnnotationParser` handles the argument grammar, `AnnotationMap` organises them by scope (document vs step, with hierarchical dotted keys for nesting), and Walker automatically merges twelve migrated decorators — `timeout`, `retry`, `delay`, `priority` and eight others — into `ResolvedStep.decorators()`. An `AnnotationIntegrationTest` demonstrates the full pipeline end-to-end. The machinery works.

Nobody in desiredstate calls it.

`GoalYamlParser` calls `Walker.resolve(rawSteps, pluginRegistry)` — the two-argument overload, which passes `AnnotationMap.empty()`. `PluginParser` does the same. Every `#@timeout(30s)` on an achieve step, every `#@retry(3)` on a provision step — silently ignored. The annotation system is live and unreachable, separated from its consumers by one missing argument.

## Two problems, not one

The gap looked simple at first: wire `AnnotationExtractor.extract()` into the parsers and pass the result to Walker's three-argument overload. But the design review caught something I'd missed.

`AnnotationExtractor` enters step-counting mode on two triggers: a line matching `steps:` or the YAML document separator `---`. Goal YAML uses `achieve:` as its step container. The extractor doesn't recognise it. Any `#@timeout` on an achieve step would be flushed to the document-level bucket — not attached to the step it was written on.

The second problem was multi-section plugin YAML. A plugin file has up to five step lists: actual-state, provision, deprovision, suspend, resume. `AnnotationExtractor` enters step mode and never exits. After the first `steps:` trigger, every `- ` item in every subsequent section — including non-step lists like CBR features — gets counted as a step, with indices entangled across sections. Walker calls each section independently with indices starting from zero. The global indices from a full-document extraction don't match.

The initial design proposed `AnnotationMap.forStepRange()` — a remapping method to slice the global indices per section. The review identified that the indices aren't flat sequential; they're hierarchical. The remapping can't work.

## extractSection()

The fix was simpler than the failed approach. A new `AnnotationExtractor.extractSection()` method enters step mode immediately — no `steps:` or `---` trigger needed. Every `- ` item is a step from the start. Callers extract each section's raw text and pass it through `extractSection()` independently.

![Annotation extraction: two methods, two purposes](images/annotation-extraction-layers.svg)

For goal YAML, the parser makes two passes: `extract()` on the full document captures goal-level annotations (`#@cost`, `#@effect`, `#@goal`), then `extractSection()` on the achieve block captures step annotations (`#@timeout`, `#@retry`). For plugin YAML, each step-containing section gets its own `extractSection()` call with indices starting from zero — no cross-section contamination.

## DomainAnnotationHandler

The twelve migrated decorators are hardcoded in Walker. Everything else — `#@audit`, future domain-specific annotations — passes through to `ResolvedStep.annotations()` and stops there. No consumer framework exists.

A new `DomainAnnotationHandler` SPI lets domains declare and consume their own annotation vocabulary:

```java
public interface DomainAnnotationHandler {
    Set<String> handledAnnotations();
    void process(ResolvedStep step, List<Annotation> annotations, AnnotationContext ctx);
}
```

Walker gains a four-argument `resolve()` overload accepting a handler list. After merging migrated decorators, it calls each handler for matching annotations. Unknown annotations get a deduplicated warning — once per annotation name, not per step — to catch typos without flooding logs.

## What this opens up

The platform foundation is in place. The next session wires it into desiredstate — `GoalYamlParser` gains two-pass extraction, `parseMetadata` switches from YAML keys to `#@` annotations for GOAP planning metadata (`#@cost`, `#@effect`, `#@benefit`, `#@precondition`), and five extension annotations map to existing infrastructure: `#@on-failure` to `ThresholdFaultPolicy`, `#@approval-required` to `HumanGating`, `#@condition` to discovery-time filtering via `VariableResolver` + `Truthiness`, `#@audit` to CloudEvent enrichment in the step pipeline, and the `DomainAnnotationHandler` SPI for anything a domain wants to invent.

The classpath-activated pattern carries through. The same goal YAML with `#@cost(5)` and `#@effect(database=present)` works under backward chaining (annotations stored in metadata, ignored by the simple planner) and under GOAP (engine's `EngineGoalPlanner` reads them for A* cost optimisation). Same YAML, richer semantics when the engine is on the classpath. The annotations are always parsed — they just activate with classpath presence, like everything else in desiredstate.
