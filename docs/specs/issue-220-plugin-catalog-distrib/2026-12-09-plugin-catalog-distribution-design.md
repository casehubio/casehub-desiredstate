# Plugin Catalog and Versioned Distribution — Design Spec

**Date:** 2026-12-09
**Issue:** #220 — Plugin catalog and versioned distribution for desiredstate plugins
**Status:** Design
**Repo:** casehubio/casehub-desiredstate
**Scope:** YAML plugins only (bridge adapters, goal YAML excluded — follow-up issues)

---

## 1. Overview

The plugin architecture (#131) is complete — three tiers implemented, all YAML plugin
infrastructure working. The gap is distribution: there is no mechanism for discovering
available plugins, validating their requirements at startup, or publishing a catalog of
plugins for developers to browse.

This design adds three components:

1. **PluginRequiresValidator** — startup validation enforcing the existing `PluginRequires`
   declarations (runtimeVersionRange, primitives, types)
2. **Plugin Catalog Format** — a static JSON index listing available plugins with Maven
   coordinates and metadata
3. **Catalog Generator** — a build-time tool that scans plugin JARs and produces the
   catalog file

**What this is NOT:** No registry service, no dependency resolver, no dynamic plugin
loading, no bridge adapter catalog, no build-time validation (Quarkus deployment module).
Plugins remain Maven dependencies discovered via classpath scanning. This work makes
existing metadata enforceable and adds a discoverability layer.

---

## 2. Audience

Internal CaseHub developers sharing reusable YAML plugins across projects, and enterprise
customers sharing plugins across their own deployments. Both audiences already operate
Maven repositories (GitHub Packages for CaseHub, Nexus/Artifactory for enterprises).

---

## 3. PluginRequiresValidator

### 3.1 Existing PluginRequires Record

`PluginRequires` already exists in `plugin/runtime/.../model/PluginRequires.java`:

```java
record PluginRequires(
    Optional<String> runtimeVersionRange,  // Maven version range syntax
    List<String> primitives,               // required StepPrimitive names
    List<String> types                     // required NodeType values
) {}
```

These fields are parsed from YAML but never validated. This component makes them
load-bearing.

### 3.2 Validation Rules

For each discovered plugin, at application startup:

| Field | Validated against | Failure meaning |
|-------|-------------------|-----------------|
| `runtimeVersionRange` | Actual desiredstate runtime version | Plugin was compiled for a different runtime version — API incompatibility risk |
| `primitives` | Registered `StepPrimitive` names in `PluginRegistry` | Plugin's steps reference primitives that aren't available — step execution will fail |
| `types` | `NodeType` values handled by registered `NodeProvisioner` instances | Plugin references node types from other plugins that aren't on the classpath |

### 3.3 Version Range Syntax

Maven version range conventions:

| Range | Meaning |
|-------|---------|
| `[1.0,2.0)` | >= 1.0 and < 2.0 |
| `[1.2,)` | >= 1.2 |
| `[1.0]` | exactly 1.0 |
| `(,2.0)` | < 2.0 |

### 3.4 Runtime Version Source

The runtime version is read from `META-INF/maven/io.casehub/casehub-desiredstate-api/pom.properties`
on the classpath. The `version` property in that file is the canonical runtime version.
Exposed via a `RuntimeVersion` record for testability.

### 3.5 Failure Mode

All validation errors across all plugins are collected, then a single
`PluginValidationException` is thrown listing every violation. The operator sees the full
picture in one error message:

```
Plugin validation failed:
  monitoring-endpoint v1.0.0:
    - Runtime version 1.1.0 is outside required range [1.2,2.0)
    - Required primitive 'graphql-call' is not registered
  alert-channel v2.1.0:
    - Required type 'monitoring-endpoint' has no provisioner
```

### 3.6 Module Placement

| Framework | Module | Lifecycle hook |
|-----------|--------|----------------|
| Quarkus | `plugin/runtime/` | `@Observes StartupEvent` |
| Spring | `plugin/spring/` | `SmartInitializingSingleton` |

The validation logic itself lives in a framework-neutral class `PluginRequiresValidator`
in `plugin/runtime/` (alongside existing `PluginDiscovery`). Framework modules call it.

### 3.7 Key Classes

| Class | Package | Responsibility |
|-------|---------|---------------|
| `PluginRequiresValidator` | `io.casehub.desiredstate.plugin.runtime` | Framework-neutral validation logic |
| `PluginValidationException` | `io.casehub.desiredstate.plugin.runtime` | Aggregated validation error |
| `RuntimeVersion` | `io.casehub.desiredstate.plugin.runtime` | Reads runtime version from classpath |
| `VersionRangeChecker` | `io.casehub.desiredstate.plugin.runtime` | Maven version range parsing and matching |

---

## 4. Plugin Catalog Format

### 4.1 Catalog Structure

A JSON file (`plugin-catalog.json`) publishable as a Maven artifact or hosted as a
static file (Git repo, S3, internal web server):

```json
{
  "catalogVersion": 1,
  "generatedAt": "2026-12-09T10:00:00Z",
  "runtimeVersion": "1.4.0",
  "plugins": [
    {
      "type": "monitoring-endpoint",
      "version": "1.0.0",
      "description": "HTTP endpoint monitoring with drift detection",
      "maven": {
        "groupId": "io.casehub.plugins",
        "artifactId": "casehub-plugin-monitoring",
        "version": "1.4.0"
      },
      "requires": {
        "runtimeVersionRange": "[1.2,2.0)",
        "primitives": ["rest-call", "compare-state", "assert"],
        "types": []
      },
      "provides": {
        "types": ["monitoring-endpoint"],
        "primitives": []
      }
    }
  ]
}
```

### 4.2 Field Descriptions

| Field | Source | Purpose |
|-------|--------|---------|
| `type` | `PluginHeader.type` | Plugin's node type identifier |
| `version` | `PluginHeader.version` | Plugin version |
| `description` | `PluginHeader.description` | Human-readable description |
| `maven` | External (catalog generator input) | Maven coordinates — how to add this plugin as a dependency |
| `requires` | `PluginRequires` | What this plugin needs to function |
| `provides.types` | Derived from `PluginHeader.type` | Node types this plugin contributes |
| `provides.primitives` | Derived from Jandex scan | Custom StepPrimitive beans in the JAR |

### 4.3 Catalog Model Records

In `plugin/api/` (shared between generator and any future tooling):

```java
record PluginCatalog(int catalogVersion, Instant generatedAt,
                     String runtimeVersion, List<PluginCatalogEntry> plugins) {}

record PluginCatalogEntry(String type, String version, String description,
                          MavenCoordinates maven, PluginRequires requires,
                          PluginProvides provides) {}

record MavenCoordinates(String groupId, String artifactId, String version) {}

record PluginProvides(List<String> types, List<String> primitives) {}
```

---

## 5. Catalog Generator

### 5.1 Module

New module: `plugin/catalog/` (`casehub-desiredstate-plugin-catalog`).
Package: `io.casehub.desiredstate.plugin.catalog`.

Standalone utility — not a runtime dependency. Depends on `plugin/api/` for catalog
model records and `plugin/runtime/` for `PluginParser`.

### 5.2 Operation

```
Input:  List of plugin JAR paths or Maven coordinates + repository URL
Output: plugin-catalog.json
```

Steps:
1. For each JAR, scan `META-INF/desiredstate/plugins/*.yaml`
2. Parse each plugin YAML with `PluginParser` → `PluginModel`
3. Read `PluginHeader` fields (type, version, description, requires)
4. If Jandex index present (`META-INF/jandex.idx`), scan for `StepPrimitive`
   implementations → `provides.primitives`
5. Map Maven coordinates from input (JAR filename convention or explicit mapping)
6. Write `PluginCatalog` as JSON via Jackson

### 5.3 Key Class

| Class | Responsibility |
|-------|---------------|
| `CatalogGenerator` | Scans JARs, extracts plugin metadata, writes catalog JSON |

### 5.4 CI Integration

For CaseHub's internal catalog:
- CI publishes plugin JARs to GitHub Packages
- A downstream CI job runs `CatalogGenerator` against all published plugin artifacts
- Output `plugin-catalog.json` is committed to a catalog repository or published as
  its own Maven artifact

Enterprises follow the same pattern against their own Maven repository.

---

## 6. Module Structure

```
plugin/
├── api/           ← existing; add PluginCatalog, PluginCatalogEntry,
│                    MavenCoordinates, PluginProvides records
├── runtime/       ← existing; add PluginRequiresValidator, RuntimeVersion,
│                    VersionRangeChecker, PluginValidationException
├── deployment/    ← existing; unchanged
├── spring/        ← existing; add Spring startup validation hook
├── testing/       ← existing; add MockPluginRequiresValidator
├── catalog/       ← NEW; CatalogGenerator standalone tool
```

---

## 7. Testing Strategy

### 7.1 PluginRequiresValidator Tests

- Valid plugin with all requirements satisfied → no exception
- Runtime version outside range → validation error
- Missing required primitive → validation error
- Missing required type → validation error
- Multiple plugins, multiple errors → all collected in single exception
- Empty PluginRequires (all fields empty/absent) → passes silently
- Plugin with no PluginRequires section → passes silently

### 7.2 VersionRangeChecker Tests

- Closed range `[1.0,2.0)` — boundary values (1.0 included, 2.0 excluded)
- Open-ended range `[1.2,)` — versions above threshold
- Exact version `[1.0]` — only exact match
- Upper-bounded `(,2.0)` — versions below threshold
- Malformed range → clear error message

### 7.3 CatalogGenerator Tests

- Single JAR, single plugin → correct catalog entry
- JAR with multiple plugin YAML files → multiple entries
- JAR with Jandex index containing StepPrimitive → provides.primitives populated
- JAR without Jandex index → provides.primitives empty
- Catalog JSON round-trips (write then parse)

---

## 8. Non-Goals

- **Build-time validation:** No Quarkus deployment module changes. Startup validation
  catches everything that matters. Build-time can be a follow-up.
- **Transitive dependency resolution:** If plugin A requires type X provided by plugin B,
  the developer must add both as Maven dependencies. No automatic pulling.
- **Dynamic plugin loading:** Plugins are still classpath dependencies. No hot-loading
  or runtime download.
- **Bridge adapter catalog:** Different distribution characteristics. Follow-up issue.
- **Goal YAML catalog:** Different consumption pattern. Follow-up issue.
- **CLI tooling:** The catalog format enables CLI tools, but building one is out of scope.

---

## 9. Migration

No breaking changes. `PluginRequires` validation is new behaviour — existing plugins
without `requires:` sections pass silently. Plugins that do declare `requires:` will
now have those declarations enforced. If a plugin's `runtimeVersionRange` is wrong, the
fix is to update the range, not to disable validation.

---

## References

- `plugin/runtime/.../model/PluginHeader.java` — existing version and requires fields
- `plugin/runtime/.../model/PluginRequires.java` — existing requires record
- `plugin/runtime/.../runtime/PluginDiscovery.java` — existing classpath discovery
- `plugin/runtime/.../runtime/PluginRuntimeBeans.java` — existing CDI wiring
- `bridge/terraform/.../ProviderRegistryClient.java` — existing download→verify→cache pattern (reference only)
- `examples/plugin-yaml/.../monitoring-endpoint.yaml` — example plugin YAML structure
- Issue #131 — plugin architecture epic (completed)
- Helm `index.yaml` — inspiration for static catalog format
- Gradle Plugin Portal — Maven-backed plugin distribution pattern
