# Plugin YAML Consolidation — Design Spec

**Issue:** casehubio/casehub-desiredstate#255
**Branch:** issue-255-plugin-yaml-consolidation
**Date:** 2026-11-30
**Depends on:** #247 (platform condition probes, PlatformVariableSource pattern)

## Summary

Consolidate desiredstate's plugin YAML surface with platform infrastructure by adopting Walker for step resolution, converting domain primitives to @Plugin records with APT code generation, and replacing manual variable wiring with DomainVariableSource. Goal achieve blocks gain full platform control flow (if/else, match, parallel, try/catch).

## Scope

### In scope
- Replace PluginParser.parseSteps() with Walker.resolve() for all step resolution
- Convert 4 domain primitives to @Plugin records
- Create SpecVariableSource and AuthVariableSource implementing DomainVariableSource
- Add VariableResolver.withDomainSources() to platform
- Change GoalDefinition.achieve() from List<AchieveAction> to List<ResolvedStep>
- Delete DesiredStatePrimitiveRegistrar, WriterAction, AchieveAction, duplicated buildResolver() methods

### Out of scope
- capability-check condition probe evaluator (no capability registry SPI exists yet)
- GoalForEachExpander production implementation (expansion logic is test-only)

## Architecture

### Platform changes (yaml-core)

Add `VariableResolver.withDomainSources(List<DomainVariableSource>)` — iterates sources, calls `withObjectScope(source.prefix(), source::resolve)` for each. Pure additive, no breaking changes.

### Desiredstate — plugin module

#### Walker adoption

`PluginParser.parseSteps(JsonNode)` is replaced with Walker-based resolution. The calling site converts `JsonNode` → `List<Map<String,Object>>` via Jackson `convertValue`, then calls `Walker.resolve(steps, registry)`. `PluginRegistry` is passed into `PluginParser` as a constructor parameter — already available in `PluginRuntimeBeans` where parsing is invoked.

`PluginModel` retains its `List<ResolvedStep>` fields. These now contain structural types (IfElseStep, ParallelStep, TryCatchFinallyStep, etc.) in addition to PluginStep.

At execution time, `StructuralStepEvaluator.evaluate()` already handles all 14 ResolvedStep variants — the execution path is untouched.

Data flow after change:
```
YAML file → Jackson YAML_MAPPER → JsonNode
  → convertValue → List<Map<String,Object>>
  → Walker.resolve(steps, pluginRegistry)
  → List<ResolvedStep> (stored in PluginModel)
  → StructuralStepEvaluator.evaluate(block, resolver, runner)
```

#### @Plugin record conversions

| Current class | New @Plugin record | capability | Record components | @Execute CDI params |
|---|---|---|---|---|
| CompareStatePrimitive | CompareStatePlugin | desired-state | field, expected, operator | ConditionEvaluator |
| JsonExtractPrimitive | JsonExtractPlugin | desired-state | source, path, target | ObjectMapper |
| GraphqlCallPrimitive | GraphqlCallPlugin | desired-state | url, query, variables | ObjectMapper |
| ApprovalGatePrimitive | ApprovalGatePlugin | desired-state | approver, message | (none) |

Each @Plugin record follows the standard pattern: record components are plugin parameters (with @Required/@Optional annotations), @Execute method parameters are CDI-injected services. APT generates:
- Action implementation (binder mapping Map<String,Object> → record → @Execute)
- JSON Schema from record components
- META-INF/yaml-plugins/ manifest for auto-registration via AptPluginSource

#### DomainVariableSource instances

`${spec.*}` and `${auth.*}` are per-node, per-execution — they depend on which YamlNodeSpec is being processed. Unlike `PlatformVariableSource` (global singleton, CDI-managed), these are created per-execution with the specific node's data:

```java
public class SpecVariableSource implements DomainVariableSource {
    private final Map<String, Object> specFields;
    public SpecVariableSource(Map<String, Object> specFields) { this.specFields = specFields; }
    @Override public String prefix() { return "spec"; }
    @Override public Object resolve(String path) { return specFields.get(path); }
}

public class AuthVariableSource implements DomainVariableSource {
    private final Map<String, String> authMap;
    public AuthVariableSource(Map<String, String> authMap) { this.authMap = authMap; }
    @Override public String prefix() { return "auth"; }
    @Override public Object resolve(String path) { return authMap.get(path); }
}
```

The duplicated `buildResolver()` methods in `YamlPluginActualStateAdapter` (line 60) and `YamlPluginProvisioner` (line 146) are replaced with a shared pattern:

```java
var sources = List.of(
    new SpecVariableSource(node.spec().fields()),
    new AuthVariableSource(authMap),
    platformVariableSource  // CDI-injected global singleton
);
var resolver = new VariableResolver(Map.of(), Set.of()).withDomainSources(sources);
```

Variable resolution flow after change:
```
Per-execution: SpecVariableSource(nodeSpec.fields()), AuthVariableSource(authMap)
CDI-injected: PlatformVariableSource (global)
  → VariableResolver.withDomainSources(allSources)
  → auto-registers ${spec.*}, ${auth.*}, ${platform.*}
```

### Desiredstate — goal module

#### GoalDefinition record change

```java
// Before
public record GoalDefinition(..., List<AchieveAction> achieve, ...) {}

// After
public record GoalDefinition(..., List<ResolvedStep> achieve, ...) {}
```

`GoalYamlParser.parseAchieve()` changes from manual step parsing (identical logic to PluginParser.parseSteps()) to `Walker.resolve()`. This requires adding a `PluginRegistry` dependency to `GoalYamlParser`.

`GoalPreFlightAdapter` changes from iterating `AchieveAction(stepType, params, condition)` to working with `ResolvedStep`. Structural steps are delegated to `StructuralStepEvaluator` for execution.

AchieveAction is deleted.

### Deletions

| File/method | Reason |
|---|---|
| DesiredStatePrimitiveRegistrar | Replaced by @Plugin APT auto-registration via AptPluginSource |
| WriterAction | Dev shim for missing primitives, no production use |
| AchieveAction | Replaced by ResolvedStep from Walker |
| PluginParser.parseSteps() method | Replaced by Walker.resolve() |
| BUILT_IN_PRIMITIVES in PluginValidator | No longer needed without WriterAction gap-filling |
| YamlPluginActualStateAdapter.buildResolver() | Replaced by DomainVariableSource injection |
| YamlPluginProvisioner.buildResolver() | Replaced by DomainVariableSource injection |

## Testing

- **Walker integration**: Plugin YAML with control flow (if/else in provision steps, parallel in actual-state steps) — proves Walker handles plugin YAML correctly
- **@Plugin record unit tests**: Each converted primitive via PluginTestExtension (plugin testing framework)
- **DomainVariableSource tests**: ${spec.field} and ${auth.token} resolution through the new VariableResolver bridge
- **Goal achieve control flow**: Goal YAML with if:, parallel:, try: in achieve blocks — proves Walker resolution end-to-end
- **Regression**: Existing plugin-yaml example (examples/plugin-yaml/) passes unchanged — validates YAML schema backward compatibility
- **Deletion verification**: Build succeeds, no dangling references to removed classes

## Risks

- **PluginParser consumers in deployment module**: YamlPluginProcessor in plugin/deployment/ may call parseSteps() — needs verification and update
- **GoalYamlParser PluginRegistry dependency**: GoalYamlParser currently has no PluginRegistry. Walker requires one — must be wired in via constructor or CDI injection
- **SpecVariableSource lifecycle**: Resolved — spec/auth sources are per-execution instances (not CDI singletons), created with the node's data at each provisioner/adapter call

## References

- platform/yaml-step-runtime Walker.java — full step resolution with 14 ResolvedStep variants
- platform/yaml-plugin-api @Plugin.java — annotation for APT code generation
- platform/yaml-plugin-processor StepPluginProcessor.java — APT processor (SchemaEmitter, BinderEmitter, RegistryEmitter)
- platform/yaml-plugin-api DomainVariableSource.java — variable source interface
- platform/yaml-step-runtime PlatformVariableSource.java — reference implementation
- platform/yaml-core VariableResolver.java — variable resolution engine
- desiredstate/plugin/runtime PluginParser.java:124-165 — current flat step parser
- desiredstate/plugin/runtime/primitives/ — 4 domain primitives to convert
- desiredstate/plugin/runtime DesiredStatePrimitiveRegistrar.java — manual registration to delete
- desiredstate/goal/core AchieveAction.java — flat step type to delete
- desiredstate/goal/yaml GoalYamlParser.java — achieve block parser to migrate
- desiredstate/plugin/runtime YamlPluginActualStateAdapter.java:60 — duplicated buildResolver()
- desiredstate/plugin/runtime YamlPluginProvisioner.java:146 — duplicated buildResolver()
- platform/yaml-step-runtime CommandCheckPlugin.java — reference @Plugin record implementation
