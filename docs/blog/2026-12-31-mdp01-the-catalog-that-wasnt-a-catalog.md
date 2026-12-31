---
layout: post
title: "The Catalog That Wasn't a Catalog"
date: 2026-12-31
entry_type: note
subtype: diary
projects: [casehubio/casehub-desiredstate]
tags: [plugin-architecture, catalog, mvel, mcp, design, cdi, quarkus]
series: issue-309-unified-typed-plugin-catalog
---

# The Catalog That Wasn't a Catalog

The issue started simple: three copies of the same 3-field record — `PluginRequirements` in platform, `PluginRequires` and `CatalogRequires` in desiredstate — sitting across two dead-code modules with zero consumers. Nineteen types, four modules, all speculative infrastructure from an earlier design pass that never got wired in. Clean it up, unify the metadata model, move on.

That lasted about twenty minutes.

## The MVEL Question

I'd been building an MVEL notebook and shell — a JShell equivalent for the MVEL expression language. The notebook already discovers and runs MVEL scripts from disk. It has its own file browser, its own execution model, optional NLP integration for finding playbooks by intent.

The question was straightforward: where does this fit in CaseHub's plugin architecture? If NLP routes a user request to an MVEL playbook, the catalog needs to know that playbook exists and what it can do. But the MVEL runner is its own sovereign runtime — it doesn't go through platform's `Walker` or `PluginRegistry`. It finds scripts on the filesystem and runs them.

This broke the assumption I'd started with. The original issue proposed a "typed plugin architecture" where different plugin kinds — step, resource, bridge — share one catalog with a content handler SPI per kind. But the MVEL runner doesn't need a content handler. It already handles its own content. What it needs is for the rest of the system to know what capabilities it provides.

## Two Orthogonal Dimensions

The first-principles analysis surfaced something the kind-based model had been hiding: **kind and format are orthogonal**.

An MVEL script can provide step primitives (kind=step, format=mvel). Or it can provide playbook execution (kind=playbook, format=mvel). A Java `@Plugin` class provides step primitives (kind=step, format=java-apt). A YAML file defines a resource lifecycle (kind=resource, format=yaml).

Kind is what capabilities the plugin provides. Format is how the content is authored and loaded. Each runtime handles its own format — the step engine knows how to discover `@Plugin` classes via APT/Jandex, the MVEL runner knows how to find scripts on disk, desiredstate knows how to parse YAML resource plugins. They're each self-sufficient.

What none of them knows is what capabilities exist in the *other* runtimes.

![Kind and format are orthogonal — a matrix of what plugins exist across both dimensions](images/kind-format-orthogonal.svg)

## Namespaced Capabilities

The existing `PluginRequires` model had two flat fields: `primitives: [String]` and `types: [String]`. Every new capability dimension — MCP domains, playbook capabilities, connector types, vocabulary schemas — would mean changing the manifest schema.

The fix: namespaced capabilities. `step.primitive:rest-call`, `resource.type:monitoring-endpoint`, `playbook:incident-response`. The catalog resolves provides-to-requires across all namespaces uniformly. Adding MVEL playbooks means registering a new namespace — not changing the catalog schema.

```java
public record Capability(
    String namespace,   // "step.primitive", "resource.type", "playbook"
    String name,        // "rest-call", "monitoring-endpoint"
    String constraint   // nullable — version range or exact version
) {}
```

The dependency resolver doesn't care whether a `step.primitive:rest-call` comes from a Java plugin, a YAML definition, or an MVEL script. It just needs the capability to exist. Cross-kind dependencies — an MVEL playbook requiring a step primitive — are resolved automatically. Same graph, same algorithm.

## Three Consumers, Not One

The catalog isn't just for validation. It has three distinct consumers:

1. **Runtimes** — cross-runtime dependency validation at boot time
2. **NLP routing** — "what can handle incident-response?" across all runtimes
3. **LLMs/agents** — structured capability discovery via MCP tool projection

![Three consumers query the catalog; three runtimes publish into it](images/three-consumers.svg)

For the LLM consumer, the manifest needs schemas — input/output descriptions that an agent can use to generate correct invocations. Which is exactly what MCP tools already carry. So the catalog projects step plugins as MCP tool definitions. One discovery path, one metadata model, three views: build-time validation, runtime routing, agent-time capability surface.

## The Store That Emerged

There's a second angle. LLMs don't just consume the catalog — they write to it.

A user says "handle an incident where the monitoring endpoint is down." No existing playbook matches. The LLM generates an MVEL playbook, using catalog metadata to compose the right primitives. It stores the playbook with NLP matching patterns. Next time someone says something similar — the catalog matches, no generation needed.

![The catalog as capability memory — LLMs generate, store, and later match playbooks](images/catalog-as-memory.svg)

The catalog is a capability memory. The system gets smarter as LLMs generate, store, and refine playbooks. The MVEL notebook's "file browser with NLP" IS the catalog — browsing catalog entries with NLP as the query mechanism.

This means the catalog handles two content modes. Referenced: compiled Java plugins live on the classpath, the runtime discovers them and publishes metadata. Stored: LLM-generated playbooks live in a `PlaybookStore` SPI, the catalog indexes them. Same manifest model for both.

## What the Review Caught

Claude ran 5 rounds of adversarial structural review against the spec. The first round found 17 issues — 6 HIGH severity. By round 4 it was down to 1 LOW.

The review caught things I hadn't considered. The `Definition.capability` field controls step-runtime-internal permission boundaries — it's not the same concept as a capability namespace and shouldn't be mapped to one. `VersionRangeChecker` belongs in the zero-dep `plugin-manifest-api` module since `CapabilityValidator` needs it and must stay framework-free for build-time use. The step version sentinel should be `"0"` not `null` to keep the `(name, version)` upsert key SQL-safe.

![The three-layer architecture after review — model, core, adapters](images/architecture-layers.svg)

## The CDI Surprise

Building it went smoothly until the full desiredstate build. The step and resource publishers were `@ApplicationScoped` CDI beans, taking `PluginRegistry` and `List<PluginModel>` as constructor parameters. Clean enough in the modules that wire those dependencies. But CDI validates *all* beans at startup — even ones nobody consumes. A module like `persistence-jpa` that transitively sees `yaml-step-runtime` on the classpath gets a `StepCapabilityPublisher` bean it never asked for, tries to resolve its `PluginRegistry` dependency, and fails because nobody in that module provides one.

The fix was obvious once the error was clear: publishers are adapters, not services. They don't need CDI lifecycle management. Each runtime constructs its own publisher with the runtime-specific registry it already has. The catalog itself — `DefaultPluginCatalog` — stays CDI-managed because its dependency (`PluginCatalogStore`) has a `@DefaultBean` NoOp fallback. The store SPI always resolves, so the catalog is safe as a CDI singleton. The publishers aren't.

![Publishers are plain objects, catalogs are CDI-managed — the pattern and why](images/publisher-wiring-pattern.svg)

This is a useful pattern to name. If a bean's constructor dependency has no default CDI provider and the dependency is runtime-specific (different implementations in different modules), the bean shouldn't be CDI-managed. The caller constructs it. If the dependency has a `@DefaultBean` fallback that always resolves, CDI management is fine. The dividing line isn't complexity — it's whether CDI can always wire the bean, everywhere it's visible.

## What This Opens Up

The MVEL runner implements `CapabilityPublisher` when it's ready — the catalog accommodates it without changes. Connectors, vocabularies, scenarios, case definitions — each registers a namespace and an adapter. The catalog doesn't grow; the namespace registry does.

The more interesting question is what happens when the catalog has enough entries that NLP routing becomes reliable. At that point the MVEL notebook isn't a file browser with optional NLP — it's an intent-driven capability surface backed by a capability memory that learns from every interaction.
