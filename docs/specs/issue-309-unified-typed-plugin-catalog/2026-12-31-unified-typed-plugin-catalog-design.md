# Unified Typed Plugin Catalog — Design Spec

**Issue:** casehubio/casehub-desiredstate#309
**Branch:** issue-309-unified-typed-plugin-catalog
**Repos:** platform (primary), desiredstate, pages
**Scale:** L / High — cross-repo architectural redesign

## Problem

Platform and desiredstate have parallel dead-code plugin catalog systems with duplicated metadata types. Three copies of the same 3-field requirements record exist (`PluginRequirements` in platform, `PluginRequires` and `CatalogRequires` in desiredstate). The dead code totals ~19 types across 4 modules with zero consumers.

Meanwhile, the live step execution layer (`yaml-plugin-api` + `yaml-step-runtime/catalog`) and desiredstate's live validation (`PluginRequiresValidator` + `VersionRangeChecker`) operate independently with no shared model.

As the platform grows to support new execution formats (MVEL playbooks, connectors, vocabularies, scenarios), there is no unified way to:
- Index capabilities across runtimes
- Validate cross-runtime dependencies
- Expose capabilities to LLM agents for discovery and composition
- Store and discover LLM-generated playbooks

## Design Direction

One plugin system with namespaced capabilities, where the catalog is a cross-runtime index — not a centralized plugin manager. Each runtime (step engine, desiredstate, MVEL runner) remains sovereign over its own discovery and execution. The catalog indexes what each runtime provides, resolves dependencies across runtimes, and projects capabilities to LLM agents via MCP.

## Architecture

Three layers:

```
┌─────────────────────────────────────────────────────────┐
│                    Consumers                            │
│  Runtimes (validation)  │  NLP (routing)  │  LLMs (MCP)│
└────────────────────────┬────────────────────────────────┘
                         │
┌────────────────────────▼────────────────────────────────┐
│              Catalog Core (plugin-catalog-core)         │
│  DefaultPluginCatalog · DependencyResolver              │
│  ConflictDetector · CatalogValidator                    │
│  McpCatalogProjection                                   │
│  PluginCatalogStore adapters (NoOp, InMem, JPA)         │
└────────────────────────┬────────────────────────────────┘
                         │
┌────────────────────────▼────────────────────────────────┐
│          Manifest Model (plugin-manifest-api)           │
│  PluginManifest · Capability · CapabilityPublisher      │
│  CapabilityValidator · VersionRangeChecker (static)     │
│  PluginCatalog SPI · PluginCatalogStore SPI             │
│  PlaybookStore SPI (Phase 2)                            │
└────────────────────────┬────────────────────────────────┘
                         │
┌────────────────────────▼────────────────────────────────┐
│               Runtime Adapters                          │
│  StepCapabilityPublisher    (yaml-step-runtime)         │
│  ResourceCapabilityPublisher (desiredstate plugin)      │
│  MvelCapabilityPublisher     (MVEL runner, future)      │
└─────────────────────────────────────────────────────────┘
```

## Manifest Model

All types in `plugin-manifest-api` module, package `io.casehub.plugin.manifest`. Zero external dependencies.

### PluginManifest

```java
public record PluginManifest(
    PluginIdentity identity,
    PluginCapabilities capabilities,
    PluginDiscoverability discoverability,
    PluginContent content,
    PluginLifecycle lifecycle
) {}
```

### PluginIdentity

```java
public record PluginIdentity(
    String name,
    String version,
    PluginCoordinates coordinates  // nullable
) {}

public record PluginCoordinates(
    String groupId,
    String artifactId,
    String version
) {}
```

### PluginCapabilities

Namespaced capabilities. The namespace is a dotted string (`step.primitive`, `resource.type`, `playbook`). The name identifies a specific capability within the namespace. The constraint is an optional version range (Maven-style) for requires, or a version for provides.

```java
public record PluginCapabilities(
    List<Capability> provides,
    List<Capability> requires
) {
    public static final PluginCapabilities NONE =
        new PluginCapabilities(List.of(), List.of());
}

public record Capability(
    String namespace,
    String name,
    String constraint  // nullable — version range for requires (e.g. ">=1.0"),
                       //            version for provides (e.g. "2.1"), null if unversioned
) {}
```

Format: `namespace:name` — e.g. `step.primitive:rest-call`, `resource.type:monitoring-endpoint`, `playbook:incident-response`. The colon separates namespace from name; the dot separates namespace segments.

**Namespace registry.** Namespaces are registered by adding an entry to this table before use. New namespaces must be proposed in the spec before being introduced in code — this prevents undocumented namespaces from proliferating across Phase 1, 2, and 3.

| Namespace | Meaning | Runtime |
|-----------|---------|---------|
| `step.primitive` | Step execution primitive | yaml-step-runtime PluginRegistry |
| `resource.type` | Desired-state resource type | desiredstate runtime |
| `bridge` | Bridge adapter capability | desiredstate bridge runtime |
| `playbook` | Executable playbook | MVEL runner (future) |
| `runtime` | Runtime version constraint | Platform version check |

The table above is the canonical registry. Any capability using a namespace not listed here is invalid. Additional namespaces must be added here before Phase 3.

### PluginDiscoverability

NLP routing uses semantic search over `description` as baseline (zero migration for existing plugins). Explicit intent patterns and tags are optional enrichment for precision-critical routing.

```java
public record PluginDiscoverability(
    String description,
    List<String> intentPatterns,
    List<String> tags,
    Map<String, Object> inputSchema,
    Map<String, Object> outputSchema
) {}
```

`inputSchema` and `outputSchema` are JSON Schema (parsed as `Map<String, Object>`). These are what MCP tool definitions project from.

### PluginContent

```java
public record PluginContent(
    ContentMode mode,
    String format,
    String location  // null for STORED (content retrieved via PlaybookStore by identity);
                     // optional path hint for REFERENCED (null for classpath-discovered Java plugins)
) {}

public enum ContentMode { REFERENCED, STORED }
```

Two content modes:

| Mode | Content home | Sovereign | Example |
|------|-------------|-----------|---------|
| REFERENCED | Classpath/filesystem | Runtime | Java @Plugin, compiled code |
| STORED | PlaybookStore SPI | Catalog | LLM-generated MVEL playbooks |

### PluginLifecycle

```java
public record PluginLifecycle(
    LifecycleStatus status,
    PluginIdentity supersededBy  // nullable — structured reference to the superseding plugin,
                                 // resolvable via catalog.resolve(supersededBy.name(), supersededBy.version())
) {}

public enum LifecycleStatus { ACTIVE, DEPRECATED, SUPERSEDED }
```

### Conflict

Produced by `ConflictDetector`, exposed via `PluginCatalog.conflicts()`.

```java
public record Conflict(
    PluginIdentity provider1,
    PluginIdentity provider2,
    Capability contested,
    ConflictKind kind
) {}

public enum ConflictKind {
    DUPLICATE_PROVIDER,      // two plugins provide the same capability in the same namespace
    VERSION_INCOMPATIBILITY  // a required version range cannot be satisfied by any provider
}
```

## SPIs

All interfaces defined in `plugin-manifest-api`.

**Optional SPIs** follow the platform SPI-adapter pattern: SPI interface in the API module, `@DefaultBean` NoOp adapter in catalog-core, real adapters in separate modules. These are: `PluginCatalogStore` and `PlaybookStore`.

**Mandatory services** have a single implementation in `plugin-catalog-core` that is always required: `PluginCatalog` → `DefaultPluginCatalog`. There is no NoOp — the catalog must always be active for validation, dependency resolution, and MCP projection to function. `CapabilityPublisher` is a contributor SPI (runtimes implement it; there is no NoOp because an empty set of publishers is valid).

### CapabilityValidator

Static utility class in `plugin-manifest-api`. Zero framework dependencies — callable from Quarkus `@BuildStep`, CDI beans, and Spring auto-configuration without CDI on the classpath.

```java
public final class CapabilityValidator {

    public record Violation(String pluginName, String pluginVersion, String message) {}

    public static List<Violation> validate(
            Collection<PluginManifest> manifests,
            String runtimeVersion,          // "unknown" at build time
            Set<String> availableCapabilities) {
        // validates runtime version range, required capabilities present
        // runtimeVersionRange check skipped when runtimeVersion.equals("unknown")
    }

    public static String formatViolations(List<Violation> violations) { ... }

    private CapabilityValidator() {}
}
```

**Three wiring points** (all three existed for `PluginRequiresValidator`; `CapabilityValidator` preserves the same static contract):

1. **Quarkus build-time** (`YamlPluginProcessor.@BuildStep`): calls `CapabilityValidator.validate()` statically, passing `"unknown"` for `runtimeVersion`. Runtime version range check is deferred to startup (identical to current behaviour).
2. **CDI startup** (`DefaultPluginCatalog.onStartup()`): calls `catalogValidator.validateAll()` after all publishers have registered. `CatalogValidator` is a CDI `@ApplicationScoped` bean that delegates to `CapabilityValidator` and additionally resolves cross-plugin dependencies against the full catalog.
3. **Spring** (`DesiredStatePluginAutoConfiguration.afterSingletonsInstantiated()`): depends on `plugin-manifest-api` only, calls `CapabilityValidator.validate()` statically. No Quarkus CDI required.

### CapabilityPublisher

Runtimes implement this to publish their capabilities to the catalog. `DefaultPluginCatalog.onStartup()` observes `StartupEvent` and iterates over all CDI instances of `CapabilityPublisher`, calling `registerAll(publisher.discover())` for each. Publishers are passive — they discover and return; the catalog orchestrates registration.

```java
public interface CapabilityPublisher {
    List<PluginManifest> discover();
}
```

**CDI wiring:** `DefaultPluginCatalog` owns the single `@Observes StartupEvent` observer. It fires before any downstream observer that relies on the catalog being populated. Example:

```java
// In DefaultPluginCatalog:
void onStartup(@Observes @Priority(1) StartupEvent event,
               Instance<CapabilityPublisher> publishers) {
    publishers.forEach(pub -> registerAll(pub.discover()));
    catalogValidator.validateAll(all());
}
```

`@Priority(1)` ensures this observer fires before other `StartupEvent` observers (Quarkus CDI: lower number = higher priority = fires first).

**Late registration (Phase 2).** Dynamic capability registration after startup (e.g., LLM-generated playbooks stored via `PlaybookStore`) is deferred to Phase 2. The event type, payload, and observer contract will be specified when `PlaybookStore` ships. Phase 1 capabilities are all classpath-discovered and registered at startup.

### PluginCatalog

The index interface. Register, query, resolve dependencies.

```java
public interface PluginCatalog {
    void register(PluginManifest manifest);
    void registerAll(Collection<PluginManifest> manifests);
    Optional<PluginManifest> resolve(String name, String version);
    List<PluginManifest> providing(String namespace, String name);
    List<PluginManifest> all();
    // Returns manifests in topological dependency order for validation.
    // Purpose: determine which registered manifests depend on which others.
    // Each runtime sequences its own initialization — this method is for
    // catalog validation only, not cross-runtime activation coordination.
    List<PluginManifest> dependencyOrder();
    List<Conflict> conflicts();
}
```

### PluginCatalogStore

Persistence for catalog index state. Adapters: `NoOpPluginCatalogStore` `@DefaultBean` (ephemeral — runtimes re-publish on boot), `InMemoryPluginCatalogStore` `@Alternative @Priority(1)`, `JpaPluginCatalogStore` `@Alternative @Priority(2)`.

**Upsert contract:** `save(manifest)` is an upsert keyed on `(PluginIdentity.name, PluginIdentity.version)`. Last-write-wins. This is the correct semantic for multi-node deployment: all nodes boot simultaneously and publish the same classpath-discovered manifests; upsert ensures idempotent registration with no duplicate entries.

```java
public interface PluginCatalogStore {
    void save(PluginManifest manifest);      // upsert by (name, version)
    void saveAll(Collection<PluginManifest> manifests);  // upsert each
    Optional<PluginManifest> load(String name, String version);
    List<PluginManifest> loadAll();
    void remove(PluginIdentity identity);
}
```

### PlaybookStore

**Phase 2.** Persistence for stored content (LLM-generated playbooks). Defined in `plugin-manifest-api` in Phase 2 when the module is extended with playbook authoring support.

```java
public interface PlaybookStore {
    // store() is an upsert keyed on identity — regenerating a playbook for
    // the same identity overwrites the previous version (last-write-wins).
    // content is UTF-8 encoded MVEL text.
    void store(PluginIdentity identity, String content);
    Optional<String> load(PluginIdentity identity);
    void remove(PluginIdentity identity);
    List<PluginIdentity> list();
}
```

## Catalog Core

New `plugin-catalog-core` module in platform, package `io.casehub.plugin.catalog.core`. Replaces the dead module of the same name.

### DefaultPluginCatalog

`ConcurrentHashMap`-backed `PluginCatalog` implementation. Fires CDI events on register/remove for downstream consumers. Owns the `@Observes StartupEvent` observer that iterates `Instance<CapabilityPublisher>` and delegates validation to `CatalogValidator` after all publishers have registered (see §CapabilityPublisher wiring above).

### DependencyResolver

Topological sort across namespaced capabilities. A plugin requiring `step.primitive:rest-call` depends on the plugin providing it. Namespace-agnostic — same algorithm for all capability types. Cycle detection reports the cycle path. Used by `PluginCatalog.dependencyOrder()`.

### CatalogValidator

CDI `@ApplicationScoped` bean. Replaces `PluginRequiresValidator` for the CDI wiring point. Delegates to `CapabilityValidator` (the static utility in `plugin-manifest-api`) for per-manifest validation, and additionally uses `PluginCatalog` to validate cross-plugin capability resolution:

- For each required capability, check that some registered plugin provides it
- Version range checking via `VersionRangeChecker` (moved from desiredstate to `plugin-manifest-api`)
- Conflict detection (two plugins providing the same capability in the same namespace)

The CDI boundary is here — `CatalogValidator` has CDI dependencies. The `@BuildStep` and Spring wiring points use `CapabilityValidator` directly.

### McpCatalogProjection

Projects step plugins as MCP tool definitions. Each step plugin's `PluginManifest` becomes an MCP tool with:
- `name` from `PluginIdentity.name`
- `description` from `PluginDiscoverability.description`
- `inputSchema` from `PluginDiscoverability.inputSchema`
- `outputSchema` from `PluginDiscoverability.outputSchema`

**Dynamic registration:** `McpCatalogProjection` registers tools at startup via the Quarkus MCP server extension's runtime tool registry (the specific API depends on the `quarkus-mcp-server` version in use at Phase 3; dynamic registration support must be verified against the available version before Phase 3 begins). Tools are not known at build time — they are populated after `DefaultPluginCatalog.onStartup()` completes.

**Name uniqueness:** MCP tool names are `PluginIdentity.name`. Two step plugins with the same name constitute a `DUPLICATE_PROVIDER` conflict and are rejected by `CatalogValidator` before the catalog is used for MCP projection. Name collisions at the MCP layer are therefore impossible if the catalog is valid.

Scoped to step plugins only. `@McpDomain` service operation tools (Qhorus, IoT, OpenClaw, etc.) continue unchanged — complementary surfaces.

## Runtime Adapters

### StepCapabilityPublisher

In `yaml-step-runtime`. Wraps the existing `PluginRegistry` / `PluginScanner` / sources. Translates each `Definition` in the registry into a `PluginManifest`:

- `Definition.name` → `PluginIdentity.name`
- **Version:** `PluginIdentity.version` = `"0"`. `Definition` has no `version` field (11 fields, none is version; `@Plugin` annotation has no version attribute). Step primitives are classpath-discovered Java classes — they do not have independent version lifecycles. The sentinel `"0"` is non-null (SQL-safe for the `(name, version)` upsert key), stable across platform releases (no catalog store churn), and signals to callers that step primitives are unversioned. Callers resolving step plugins use `catalog.resolve(name, "0")`.
- `Definition.description` → `PluginDiscoverability.description`
- `Definition.inputs` → `PluginDiscoverability.inputSchema` (JSON Schema from Parameter map, using same logic as `StepSchemaComposer`)
- `Definition.outputs` → `PluginDiscoverability.outputSchema` (same logic, applied to outputs map)
- **Variants:** `Definition.variants` collapse into `inputSchema` as a `oneOf` schema — the same compositing logic `StepSchemaComposer` already applies. Variants are not separate manifests; they represent alternate parameter sets for the same plugin identity. The MCP tool name is `Definition.name`; the tool's `inputSchema` is the composite `oneOf` with one variant per `Definition.variants` entry.
- **Capability:** ALL step plugins provide `step.primitive:<definition.name>`, regardless of `Definition.capability` value. The namespace identifies what the capability IS to the catalog — a step execution primitive. The `capability` field is a step-runtime-internal permission boundary (playbooks declare which capability groups they need via `PlaybookCapabilities`; `LevelFilteredRegistry` filters available steps accordingly). This is a runtime concern, not a catalog concern. The `capability` value is preserved as a tag: `"capability:<value>"` in `PluginDiscoverability.tags` (e.g., `"capability:condition-probes"`, `"capability:desired-state"`).
- **Domain:** `Definition.domain` (nullable) is preserved as a tag: `"domain:<value>"` in `PluginDiscoverability.tags` when non-null (e.g., `"domain:observability"`). The domain grouping is used by `PluginRegistry.actionsInDomain()` for step-runtime filtering. The catalog does not need a first-class domain field — tags are queryable and sufficient.
- `ContentMode.REFERENCED`, format `"java-plugin"`

No changes to `Definition`, `@Plugin`, `Walker`, `PluginRegistry`, or any source. The adapter reads what the existing system already knows.

### ResourceCapabilityPublisher

In desiredstate `plugin/runtime`. Translates loaded `PluginModel` entries into `PluginManifest`:

- `PluginHeader.type` → `PluginIdentity.name`
- `PluginHeader.version` → `PluginIdentity.version`
- `PluginHeader.capabilities` → `PluginManifest.capabilities` — **passed through directly**. After migration, `PluginHeader.capabilities` is a `PluginCapabilities` with explicit `provides` and `requires` lists deserialized from the new YAML format. The publisher reads `header.capabilities()` and wraps it into the manifest; it does not re-derive capabilities from other header fields.
- `PluginHeader.description` → `PluginDiscoverability.description`
- `ContentMode.REFERENCED`, format `"yaml-resource"`

### MVEL Adapter (Future)

Not implemented in this issue. The adapter pattern is established; MVEL implements `CapabilityPublisher` when ready. The catalog and manifest model accommodate it without changes.

## LLM Playbook Authoring

LLM-generated playbooks enter through a catalog MCP tool: `playbook.create`. Accepts MVEL script text, manifest metadata (description, intent patterns, capabilities), and optional validation parameters. Internally: validates manifest, calls `PlaybookStore.store()`, indexes the manifest in the catalog. The new capability is immediately discoverable via MCP.

This closes the agent loop: discover capabilities → compose a playbook → store it → it becomes a discoverable capability.

## Migration and Deletion

**No remnants.** Every old type is migrated or deleted.

### Platform — delete entirely

| Module | Types | Action |
|--------|-------|--------|
| `plugin-catalog-api` | 8 (PluginCatalog, PluginManifest, PluginRepository, PluginCoordinates, PluginRequirements, PluginPackage, PluginEvent, ConflictException) | Delete module from reactor POM. Delete directory. |
| `plugin-catalog-core` | 5 (DefaultPluginCatalog, ManifestParser, FilesystemPluginRepository, DependencyResolver, ConflictDetector) | Delete module from reactor POM. Delete directory. |

### Desiredstate — migrate then delete

| Type | Action |
|------|--------|
| `PluginRequires` | Migrate. `PluginHeader.requires` → `PluginHeader.capabilities` (type `PluginCapabilities` from plugin-manifest-api). All call sites updated. File deleted. |
| `PluginRequiresValidator` | Replace. CDI wiring point → `CatalogValidator` in platform. Build-time and Spring wiring points → `CapabilityValidator` static utility in `plugin-manifest-api`. All three wiring points rewired without Quarkus CDI dependency in build-time or Spring contexts. File deleted. |
| `VersionRangeChecker` | Move to platform `plugin-manifest-api`. Pure Java utility with zero external dependencies — qualifies for the zero-dep module. Used by `CapabilityValidator` (same module) and `CatalogValidator` (in `plugin-catalog-core`, which depends on `plugin-manifest-api`). File deleted from desiredstate. |
| `plugin/catalog/` module | Delete entirely (PluginCatalog, CatalogEntry, CatalogGenerator, CatalogRequires, MavenCoordinates, PluginProvides). Remove from reactor POM. |

### PluginHeader migration

```java
// BEFORE
public record PluginHeader(
    String type, String version, String resyncInterval,
    Map<String, PluginAuthStanza> auth, String description,
    PluginRequires requires
) {}

// AFTER
public record PluginHeader(
    String type, String version, String resyncInterval,
    Map<String, PluginAuthStanza> auth, String description,
    PluginCapabilities capabilities
) {}
```

**New YAML format for `PluginHeader.capabilities`.** All existing plugin YAMLs must be rewritten:

```yaml
# BEFORE — PluginHeader.requires (flat structure)
requires:
  runtimeVersionRange: "[0.2,1.0)"
  primitives:
    - rest-call
  types:
    - monitoring-endpoint

# AFTER — PluginHeader.capabilities (namespaced structure)
capabilities:
  provides:
    - namespace: resource.type
      name: monitoring-endpoint     # = header.type()
      constraint: "1.0"             # = header.version()
  requires:
    - namespace: runtime
      name: casehub
      constraint: "[0.2,1.0)"       # was runtimeVersionRange
    - namespace: step.primitive
      name: rest-call               # was primitives list entry
```

**Mapping rules for migration:**
- `runtimeVersionRange: "R"` → `Capability(namespace="runtime", name="casehub", constraint="R")`
- `primitives: [P]` → `Capability(namespace="step.primitive", name=P, constraint=null)` per entry
- `types: [T]` → `Capability(namespace="resource.type", name=T, constraint=null)` per entry — **entries matching `header.type()` are dropped** (they were implicit self-checks in the old model; in the new capabilities model, a self-dependency creates a cycle in `DependencyResolver`)
- `provides` section is now explicit (was inferred from `header.type` by `PluginRequiresValidator`) → `Capability(namespace="resource.type", name=header.type(), constraint=header.version())`

As defence in depth, `DependencyResolver` ignores self-edges when building the dependency graph (a plugin cannot depend on itself). The existing dead-code `DependencyResolver` already does this.

A plugin with no requires and no provides omits the `capabilities:` key entirely (deserialized as `PluginCapabilities.NONE`).

### Verification gate

After migration, the following grep across both repos must return zero hits:

```
grep -rn "PluginRequires\|CatalogRequires\|CatalogEntry\|CatalogGenerator\|PluginProvides\|PluginRequirements\|PluginPackage\|PluginRepository\|ConflictException\|FilesystemPluginRepository\|ManifestParser" --include="*.java"
```

The grep matches old type names only — not package names. The old `plugin-catalog-api` package (`io.casehub.plugin.catalog`) is a prefix of the new `plugin-catalog-core` package (`io.casehub.plugin.catalog.core`), so a package-level match would produce false positives against the new module.

### Dependency changes

| Module | Adds | Removes |
|--------|------|---------|
| desiredstate `plugin/runtime` | `plugin-manifest-api` | `PluginRequires` (self-contained) |
| desiredstate `plugin/catalog` | — | Deleted entirely |
| platform `yaml-step-runtime` | `plugin-manifest-api` | — |
| platform `plugin-catalog-api` | — | Deleted |
| platform `plugin-catalog-core` (new) | `plugin-manifest-api` | — |

### Pages

TS types for the manifest model generated from JSON Schema (produced by `victools/jsonschema-generator` from Java records). CI validation step verifies hand-ported TS types match the generated schema. Existing step layer types (`Definition`, `Parameter`, `PluginMeta`) unchanged — manifest is additive.

## Schema Authority

Java records in `plugin-manifest-api` are the source of truth. JSON Schema generated using `victools/jsonschema-generator` during the Maven build. CI verification step validates TS types in pages against the generated schema — build fails on divergence.

**Rationale for Java-first (not schema-first).** The issue body proposed schema-first (JSON Schema as the authoritative contract, Java and TS generated from it). This design goes Java-first for the following reasons:

1. The platform has no existing schema DSL toolchain — no JSON Schema editors, generators, or validation workflows. Java records are compiled, type-checked, and readable as first-class artifacts.
2. `victools/jsonschema-generator` produces the JSON Schema from records during the Maven build. The schema is always consistent with the implementation by construction — there is no separately maintained schema file that can diverge.
3. TypeScript types are validated against the generated schema in CI, so the TypeScript layer never diverges. This achieves the schema-first goal (TypeScript cannot diverge from Java) without the ceremony of maintaining a schema file separately.
4. If a schema-first toolchain (e.g., Avro, Protobuf, JSON Schema with code gen) becomes appropriate later, the migration path is straightforward: the Java records are already the schema.

## MCP and @McpDomain Coexistence

Two complementary MCP tool surfaces:

| Surface | Source | Tools | Example |
|---------|--------|-------|---------|
| Catalog projection | `McpCatalogProjection` | Step plugins as callable tools | `rest-call`, `http-get`, `log` |
| Service operations | `@McpDomain` + `DomainModelRegistry` | CDI service operation tools | Qhorus messaging, IoT devices, case accountability |

Agents see both in their tool list. Catalog-projected tools are plugin capabilities; `@McpDomain` tools are service operations.

## NLP Routing

Baseline: semantic search over `PluginDiscoverability.description` via platform's `CaseRetriever` SPI (neocortex vector embeddings). Zero migration — existing `Definition.description` values carry forward through the manifest.

Enrichment: explicit `intentPatterns` and `tags` in the manifest for precision-critical routing. Generated playbooks include explicit patterns (the generating LLM captures the intent that produced the playbook).

## Implementation Phasing

| Phase | Delivers | Modules |
|-------|----------|---------|
| 1 | `plugin-manifest-api` (incl. `CapabilityValidator`, `VersionRangeChecker`, `CapabilityPublisher` SPI, `PluginCatalog` SPI, `PluginCatalogStore` SPI) + `plugin-catalog-core` (`DefaultPluginCatalog`, `DependencyResolver`, `CatalogValidator`) + `StepCapabilityPublisher` + `ResourceCapabilityPublisher` + dead code deletion + `PluginRequires` migration | platform, desiredstate |
| 2 | `PlaybookStore` SPI + adapters + NLP discoverability (semantic search baseline) + `playbook.create` MCP tool | platform |
| 3 | `McpCatalogProjection` for step plugins (pending verification that `quarkus-mcp-server` supports dynamic tool registration) + namespace governance documentation | platform |

**SPIs by phase:**

| SPI | Module | Phase |
|-----|--------|-------|
| `CapabilityPublisher` | `plugin-manifest-api` | 1 |
| `PluginCatalog` | `plugin-manifest-api` | 1 |
| `PluginCatalogStore` | `plugin-manifest-api` | 1 |
| `PlaybookStore` | `plugin-manifest-api` | 2 |

Each phase delivers independent value. Phase 1 is the structural foundation — after it lands, all old types are gone and the catalog indexes capabilities from both runtimes.

## Open Questions

- **Goals:** Planning-time capability resolution (engine goals) vs boot-time classpath checking. Likely a separate capability namespace (`goal.capability`) with its own runtime adapter. Deferred — not blocking Phase 1.
- **Manifest location convention:** `META-INF/casehub-plugin.yaml` per JAR, or discovered programmatically by each runtime? Since runtimes are sovereign (D6), this is a per-runtime decision — no mandated convention needed initially.
- **McpCatalogProjection dynamic registration:** Before Phase 3 begins, verify that the `quarkus-mcp-server` extension version in use supports programmatic tool registration at startup (not build-time-only). If it does not, Phase 3 implementation requires either upgrading the extension or using a `@BuildStep` APT scanner approach — a separate design decision.

## References

- casehubio/casehub-desiredstate#309 — issue body (deep analysis, design direction, cross-repo scope)
- casehubio/casehub-desiredstate#220 — original plugin catalog implementation (reworked by this design)
- casehubio/casehub-desiredstate#255 — plugin YAML consolidation (desiredstate → platform step runtime)
- `platform/yaml-plugin-api/src/main/java/io/casehub/yaml/plugin/api/Definition.java` — step execution Definition record
- `platform/yaml-plugin-api/src/main/java/io/casehub/yaml/plugin/api/PluginRegistry.java` — step execution registry SPI
- `platform/yaml-step-runtime/src/main/java/io/casehub/yaml/step/catalog/CompositePluginRegistry.java` — live registry impl
- `platform/yaml-step-runtime/src/main/java/io/casehub/yaml/step/catalog/PluginScanner.java` — APT/reflection scanner
- `platform/yaml-step-runtime/src/main/java/io/casehub/yaml/step/catalog/StepSchemaComposer.java` — JSON Schema from Definition
- `desiredstate/plugin/runtime/src/main/java/io/casehub/desiredstate/plugin/model/PluginRequires.java` — live requirements record (migrated)
- `desiredstate/plugin/runtime/src/main/java/io/casehub/desiredstate/plugin/runtime/PluginRequiresValidator.java` — live validator (replaced)
- `desiredstate/plugin/runtime/src/main/java/io/casehub/desiredstate/plugin/runtime/VersionRangeChecker.java` — version range logic (moved)
- `desiredstate/plugin/runtime/src/main/java/io/casehub/desiredstate/plugin/model/PluginModel.java` — resource plugin content model
- `desiredstate/plugin/runtime/src/main/java/io/casehub/desiredstate/plugin/model/PluginHeader.java` — resource plugin header (migrated)
- `platform/plugin-catalog-api/` — dead code, 8 types (deleted)
- `platform/plugin-catalog-core/` — dead code, 5 types (deleted)
- `desiredstate/plugin/catalog/` — dead code, 6 types (deleted)
- `pages/packages/yaml-core/src/step/` — TS step execution layer (unchanged, manifest types additive)
- Decisions: D1–D13 in `specs/issue-309-unified-typed-plugin-catalog/decisions.md`
