---
layout: post
title: "Making PluginRequires Load-Bearing"
date: 2026-12-09
entry_type: note
subtype: diary
projects: [casehubio/casehub-desiredstate]
tags: [plugin, distribution, catalog, validation]
---

# Making PluginRequires Load-Bearing

The plugin architecture has been complete since #131 — three surfaces (YAML, annotations, TypeScript DSL), a full step pipeline with primitives, fault policies, CBR, RAS situations. But the `PluginRequires` record in every plugin header was decorative. It declared a runtime version range, listed required primitives and required types, and nothing ever checked any of it.

This session makes those declarations enforceable and adds the first layer of plugin distribution infrastructure.

## The Gap

A YAML plugin like `monitoring-endpoint` already declares its requirements:

```yaml
plugin:
  type: monitoring-endpoint
  version: 1.0.0
  requires:
    runtimeVersionRange: "[1.0,2.0)"
    primitives: [rest-call, compare-state, assert]
    types: []
```

`PluginParser` faithfully parses this into a `PluginRequires` record. `PluginRuntimeBeans` faithfully ignores it. If a plugin depends on a primitive that isn't registered or a type that has no provisioner, the failure shows up at reconciliation time — a `StepResult.FAILED` from somewhere deep in the step pipeline, with no indication that the root cause is a missing dependency declared right there in the YAML.

The fix is validation at two points: build-time (Quarkus) and startup (both frameworks).

## VersionRangeChecker

Maven version range syntax is small enough to implement without pulling in `maven-artifact`. Four range styles — closed-open `[1.0,2.0)`, open-ended `[1.2,)`, exact `[1.0]`, upper-bounded `(,2.0)` — plus the bracket semantics (`[` inclusive, `(` exclusive).

The tricky part was qualifier-bearing versions. The project version is `0.4-SNAPSHOT`, and `Integer.parseInt("4-SNAPSHOT")` doesn't end well. We strip the qualifier portion before numeric comparison — `0.4-SNAPSHOT` becomes `0.4` for range matching. This treats snapshots as equivalent to their release version for compatibility checking, which matches Maven's own behaviour for version ranges.

## Validation Wiring

![PluginRequires validation flow](images/plugin-requires-validation.svg)

The validator is framework-neutral — `PluginRequiresValidator.validate()` takes a collection of `PluginModel` instances, the runtime version string, and the sets of registered primitives and types. It returns a list of `RequiresViolation` records. No CDI, no Spring, no exceptions. The framework modules decide what to do with the violations.

Three checks per plugin:

1. **Runtime version** — is the actual runtime version inside the declared range? Skipped when version is "unknown" (the build-time path can't reliably resolve it yet).
2. **Primitives** — is every declared primitive name registered in the `PluginRegistry`? Catches missing step implementations before they fail at runtime.
3. **Types** — does every declared type have a `NodeProvisioner`? Catches cross-plugin dependencies where one plugin references another's node type.

All violations across all plugins are collected into a single error message. The operator sees the full picture in one exception, not a cascade of individual failures.

The wiring goes to three places: `PluginRuntimeBeans.onStartup()` for CDI, `YamlPluginProcessor.discoverAndValidatePlugins()` for Quarkus build-time (primitives and types only — runtime version deferred), and `DesiredStatePluginAutoConfiguration.validatePluginRequires()` for Spring.

## The Catalog

With validation covered, the second half is discoverability. How does a developer find available plugins before adding them as Maven dependencies?

The answer is a static JSON catalog file — a machine-readable index listing every published plugin with its Maven coordinates, version, requirements, and what it provides. Think Helm's `index.yaml`, but for desiredstate plugins.

```json
{
  "catalogVersion": 1,
  "entries": [
    {
      "kind": "plugin",
      "type": "monitoring-endpoint",
      "version": "1.0.0",
      "deprecated": false,
      "maven": {
        "groupId": "io.casehub.plugins",
        "artifactId": "casehub-plugin-monitoring",
        "version": "1.4.0"
      },
      "requires": { "runtimeVersionRange": "[1.2,2.0)", ... },
      "provides": { "types": ["monitoring-endpoint"], ... }
    }
  ]
}
```

The `kind` field is forward-looking — "plugin" now, "bridge" later when bridge adapter catalog support follows. `deprecated` and `supersededBy` give enterprises a signalling mechanism for security advisories.

A new `plugin/catalog/` module houses the catalog records and a `CatalogGenerator` that scans plugin JARs, reads their `PluginHeader` metadata, and writes the catalog JSON. CI runs the generator after publishing plugin artifacts. Enterprises run the same tool against their own Nexus or Artifactory.

## What This Opens Up

The catalog format is intentionally a foundation, not a finished product. CLI tooling (`casehub plugin search monitoring`), IDE integration, and Maven BOM generation are all natural consumers. The `provides` field enables reverse lookups — "which plugin provides type X?" — which is the query a developer actually asks when their `PluginRequires.types` check fails at startup.

The validation infrastructure also unblocks something subtler: now that `PluginRequires` is enforced, plugin authors have a reason to declare their requirements accurately. Declarations that are never checked tend to rot. Declarations that fail the build stay correct.
