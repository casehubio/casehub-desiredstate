---
layout: post
title: "Write a Record, Get a Runtime"
date: 2026-12-01
entry_type: article
subtype: technical
projects: [casehubio/casehub-desiredstate, casehubio/platform]
tags: [plugin, apt, code-generation, domain-primitives, desired-state, yaml-plugin]
series: issue-249-goal-playbook-unification
---

# Write a Record, Get a Runtime

Every desired-state domain needs the same handful of primitives. Compare current state against expected state. Call an external API. Extract a value from a JSON response. Gate a step behind human approval. These are small, well-defined operations — and until recently, every one of them in desiredstate was hand-coded as a separate `Action` implementation registered through a manual `DesiredStatePrimitiveRegistrar`.

That registrar was 83 lines of wiring code. Each primitive was a class with an `execute(Map, ServiceRegistry)` method that manually parsed its parameters. Four primitives, four parsers, one registrar, and a `WriterAction` fallback that existed solely as a gap-fill for step types nobody had implemented yet. If you wanted to add a fifth primitive — say, a certificate expiry check — you'd copy one of the existing classes, wire it into the registrar, write a test, and hope you matched the parameter naming convention.

Meanwhile, platform already had `@Plugin` records with APT code generation. The gap was embarrassing.

## What @Plugin Gives You

A `@Plugin` record is a Java record with annotations:

```java
@Plugin(value = "compare-state", capability = "desired-state",
        description = "Evaluate conditions to determine node status")
public record CompareStatePlugin(
        @Optional String absentWhen,
        @Optional String driftedWhen,
        @Optional String presentWhen) {

    @Execute
    public Result run(ConditionEvaluator conditionEvaluator) {
        // ... evaluate conditions, return Result.of(Map.of("nodeStatus", "PRESENT"))
    }
}
```

At compile time, APT generates three things from this single record:

1. **An `Action` implementation class** that constructs the record from a parameter map and calls the `@Execute` method, resolving services from the `ServiceRegistry`.
2. **A JSON Schema** at `META-INF/yaml-plugins/compare-state.schema.json` describing the parameters, their types, and which are required.
3. **A registry manifest** at `META-INF/yaml-plugins/compare-state.json` pointing to the action class.

At runtime, `AptPluginSource` scans `META-INF/yaml-plugins/`, loads the manifests, and registers everything into a `CompositePluginRegistry`. The `CatalogStepRunner` resolves step types from the registry and executes them. No registrar. No manual wiring. No gap-fill fallbacks.

![Record to execution flow](images/plugin-record-to-execution.svg)

The parameter naming convention is automatic — `absentWhen` in the Java record becomes `absent-when` in YAML. `@Required` and `@Optional` drive schema validation at compile time and step validation at runtime. The record's constructor is the validation layer.

## Why This Matters for Domain Authors

The desiredstate runtime is generic by design — it handles graphs, transitions, reconciliation loops, and fault escalation. Domains plug in via SPIs. But the most common customisation point isn't a full `NodeProvisioner` or `ActualStateAdapter` — it's a step primitive. A small operation that runs inside a larger step pipeline.

Before `@Plugin`, adding a domain primitive meant understanding the `Action` interface, the `ServiceRegistry` lookup pattern, the parameter map convention, and the registrar wiring. It was a framework exercise, not a domain exercise. The domain logic — "compare these conditions and return a status" — was 8 lines buried inside 40 lines of infrastructure.

With `@Plugin`, the domain logic _is_ the entire file. The record fields are the parameters. The `@Execute` method is the behaviour. Everything else is generated.

This shifts the authoring model from "implement a framework interface" to "describe what your primitive does." A domain author who knows nothing about `Action`, `ServiceRegistry`, or `PluginRegistry` can write a working primitive by writing a Java record.

## Real-World Primitives

The four primitives that shipped with desiredstate are foundational — they appear in almost every domain:

![Domain landscape](images/plugin-domain-landscape.svg)

**`compare-state`** evaluates conditions to determine whether a node is PRESENT, ABSENT, DRIFTED, or UNKNOWN. It's the building block for actual-state detection. An infrastructure domain uses it to check whether a VM is running (`present-when: ${spec.healthEndpoint} responds 200`). An IoT domain uses it to verify firmware versions. A compliance domain uses it to detect configuration drift.

**`graphql-call`** executes HTTP queries against external APIs. Cloud providers expose their control planes as GraphQL or REST — a step pipeline that provisions a database, waits for it to become available, and configures its schema needs to call these APIs at each stage. The primitive handles serialisation, custom headers, timeouts, and interruption, returning the status code and response body for downstream extraction.

**`json-extract`** pulls values out of JSON responses by dot-path expressions. `data.user.email` navigates nested objects. `items.1` indexes arrays. Missing paths are silently omitted from the output — this is intentional. A step that extracts three fields from an API response shouldn't fail because one optional field is absent. The extracted values become variables for subsequent steps.

**`approval-gate`** blocks step execution pending human approval. It returns a "pending" status with the gate name, reason, and approver — the reconciliation loop picks this up via the `PendingApprovalHandler` SPI and routes it to whatever approval system the deployment uses. Production deploys, schema migrations, anything where a human needs to look before proceeding.

These four cover the common patterns, but the model is designed for extension. A monitoring domain might add a `prometheus-query` primitive that evaluates PromQL against a metrics endpoint. A messaging domain might add a `queue-depth` primitive that checks whether a message backlog exceeds a threshold. A financial domain might add a `ledger-balance` primitive that verifies account reconciliation. Each is a record, a method, and an annotation.

## The Variable Resolution Chain

Primitives don't run in isolation — they receive variable bindings from the step pipeline. Two `DomainVariableSource` implementations handle this:

**`SpecVariableSource`** exposes the node's spec fields as `${spec.name}`, `${spec.host}`, `${spec.port}`. When a plugin YAML step references `${spec.healthEndpoint}`, the resolver looks up the `healthEndpoint` field from the `YamlNodeSpec` that the graph compiler produced for that node.

**`AuthVariableSource`** exposes resolved credentials as `${auth.token}`, `${auth.apiKey}`. Credential references in the plugin YAML point to entries in the `CredentialResolver` SPI — which might read from environment variables, HashiCorp Vault, AWS Secrets Manager, or any other backend. The plugin author writes `${auth.bearer}` in their step YAML and the credential materialises at runtime.

Both sources are composed through `PluginResolverFactory`, which builds a `VariableResolver` chain for each step execution. The provisioner and the actual-state adapter share the same factory — there's exactly one path through which variables resolve, and it's tested once.

## Testing Through the Binder Path

The old tests instantiated primitive classes directly — `new CompareStatePrimitive(evaluator)` — and called `execute(Map, ServiceRegistry)`. They tested the domain logic, but they didn't test the path that production uses: APT-generated action → registry resolution → parameter binding → execution.

The new tests go through the full binder path:

```java
@BeforeAll
static void setup() {
    registry = new CompositePluginRegistry();
    new AptPluginSource(new ObjectMapper()).populate(registry);
    services = new MapServiceRegistry();
    services.register(ConditionEvaluator.class, evaluator);
}

Result execute(Map<String, Object> params) {
    var definition = registry.resolve("compare-state")
            .orElseThrow(() -> new AssertionError("not registered"));
    return definition.action().execute(params, services);
}
```

This catches a class of bugs the old tests couldn't: a misspelled `@Plugin` name, a parameter type that Jackson can't deserialise, a service that the generated action expects but the registry doesn't provide, a kebab-case conversion that mangles a field name. The test is seven lines of setup and one line per assertion. A reader can see exactly what parameters a primitive accepts and what it produces.

## What the Model Prevents

Compile-time validation catches several categories of error that manual registration deferred to runtime:

- **Missing `@Execute` method.** The processor fails the build if no method is annotated.
- **Wrong return type.** The method must return `Result`. The processor checks.
- **Unsupported parameter types.** Fields must map to JSON Schema types. `Map<String, Object>` works. `InputStream` doesn't. The processor tells you at compile time, not when a user's YAML hits the step runner.
- **Duplicate registrations.** Two `@Plugin` records with the same `value` produce a build failure. The old registrar would silently overwrite.

The JSON Schema that APT generates also drives the `PluginValidator` in the deployment module. When a plugin YAML file references `compare-state` with `absent-when: ${spec.healthy}`, the validator can verify that `absent-when` is a valid parameter for `compare-state` — with Levenshtein-distance typo suggestions if it isn't.

## The Pattern Repeats

This isn't unique to desiredstate. The same APT processor works for any module that needs step-type primitives. Platform's condition probes — `command-check`, `health-check`, `port-check`, `process-check`, `file-check`, `config-check` — are all `@Plugin` records. Connectors define their own primitives for domain-specific operations. The graphql-generator APT that produces REST and GraphQL endpoints from `@McpDomain` interfaces uses the same compile-time generation philosophy.

The common thread: write the domain type, let the processor generate the framework integration. The closer you can get to "the domain logic _is_ the entire file", the fewer places a domain author can get lost in framework mechanics. `@Plugin` records are one expression of that principle. `@DesiredState` graphs, `@Goal` definitions, and bridge manifests are others. Each surface has a different shape, but the authoring model is the same: declare what you mean, let the machinery handle how.
