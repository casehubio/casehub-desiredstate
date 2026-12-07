# Declarative Rollback Actions for Goals

**Issue:** #282
**Branch:** issue-282-declarative-rollback
**Date:** 2026-12-07

## Summary

Add a `rollback:` block to goal YAML that declares cleanup steps executed during
deprovision. When the invalidation engine (#281) clears a resolution and the DS
runtime deprovisioning path runs, the rollback steps execute with the old
resolution's output values as variables — enabling cleanup of side effects
(e.g., unregistering an old phone number when switching to a new one).

## YAML Surface

```yaml
name: register-signal
provides: [signal-registration]
achieve:
  - json-rpc:
      method: register
      params: { account: "${var.number}" }
rollback:
  - json-rpc:
      method: unregister
      params: { account: "${var.number}" }
```

The `rollback:` block follows the same syntax as `achieve:` — a list of steps
parsed by the same step resolution pipeline (`Walker.resolve()`). Steps are
`List<ResolvedStep>`, identical in type to achieve steps.

## Changes by Module

### goal/api — GoalDefinition

Add a `rollback` field to `GoalDefinition`:

```java
public record GoalDefinition(
        String name,
        // ... existing fields ...
        List<GoalOutput> outputs,
        List<ResolvedStep> rollback) {   // NEW
```

Add a convenience constructor and builder method. The compact constructor
defaults `rollback` to `List.of()` when null, same as `achieve`.

### goal/yaml — GoalYamlParser

Add `parseRollback()` mirroring `parseAchieve()`:

```java
private List<ResolvedStep> parseRollback(JsonNode goalNode) {
    // Same pattern as parseAchieve() — reads "rollback" array,
    // delegates to Walker.resolve() with pluginRegistry
}
```

Wire into the main `parse()` method alongside `achieve`. Add
`extractRollbackSection()` for annotation support, mirroring
`extractAchieveSection()`.

### goal/adapter-ds — GoalNodeSpec

Add a `resolvedOutputs` field to carry the resolution's output values at
compile time:

```java
public record GoalNodeSpec(GoalDefinition goal,
                            Map<String, Object> resolvedOutputs) implements NodeSpec {
    // ...
}
```

`GoalGraphCompiler` populates `resolvedOutputs` from `GoalResolutionStore` when
compiling the graph. This embeds the output values into the spec itself, making
it self-contained. The provisioner reads rollback variables from the spec, not
from the resolution store.

**Why not read from the store at deprovision time:** The invalidation observer
clears resolutions from `GoalResolutionStore` *before* replanning. By the time
the reconciliation loop runs deprovision for old nodes, the store no longer
holds the old values. Embedding at compile time avoids this race.

### goal/adapter-ds — GoalGraphCompiler

Pass `GoalResolutionStore` as a constructor parameter. When compiling, look up
each goal's resolution and embed outputs in `GoalNodeSpec`:

```java
Resolution res = resolutionStore.resolve(resolved.name()).orElse(null);
Map<String, Object> outputs = res != null ? res.outputValues() : Map.of();
GoalNodeSpec spec = new GoalNodeSpec(resolved.definition(), outputs);
```

### goal/runtime — GoalNodeProvisioner (NEW)

New class registered for `NodeType.of("goal")`:

```java
@ApplicationScoped
@DefaultBean
public class GoalNodeProvisioner implements NodeProvisioner {

    @Inject StepRunner stepRunner;

    @Override
    public Set<NodeType> handledTypes() {
        return Set.of(GoalNodeSpec.GOAL_NODE_TYPE);
    }

    @Override
    public ProvisionResult provision(DesiredNode node, ProvisionContext ctx) {
        GoalNodeSpec spec = (GoalNodeSpec) node.spec();
        List<ResolvedStep> steps = spec.goal().achieve();
        if (steps.isEmpty()) return ProvisionResult.alreadyConverged();

        StepResult result = stepRunner.run(new BlockStep(steps), buildContext(ctx));
        return result.success()
            ? ProvisionResult.success()
            : ProvisionResult.failed(result.error());
    }

    @Override
    public DeprovisionResult deprovision(DesiredNode node, DeprovisionContext ctx) {
        GoalNodeSpec spec = (GoalNodeSpec) node.spec();
        List<ResolvedStep> rollback = spec.goal().rollback();
        if (rollback.isEmpty()) return DeprovisionResult.success();

        try {
            StepContext stepCtx = buildContextWithVariables(ctx, spec.resolvedOutputs());
            stepRunner.run(new BlockStep(rollback), stepCtx);
        } catch (Exception e) {
            // Best-effort: log but don't fail deprovision
            LOG.warning("Rollback failed for " + node.id() + ": " + e.getMessage());
        }
        return DeprovisionResult.success();
    }
}
```

**Variable resolution:** The provisioner reads old output values from
`spec.resolvedOutputs()` — embedded at compile time by `GoalGraphCompiler`.
No dependency on the resolution store at deprovision time.

**Registration:** `@DefaultBean` in CDI, `@ConditionalOnMissingBean` in Spring.
Downstream consumers can override with a higher-priority provisioner.

### goal/runtime-spring — Spring GoalNodeProvisioner bean

Add a `@Bean @ConditionalOnMissingBean` method to `GoalAutoConfiguration`
creating a `GoalNodeProvisioner` instance with constructor injection.

### goal/runtime — GoalRuntimeBeans

Add `@Produces @DefaultBean` for `GoalNodeProvisioner`.

## Failure Semantics

Rollback is best-effort. If a rollback step fails:
1. The exception is caught and logged at WARNING level
2. `DeprovisionResult.success()` is returned
3. The DS runtime proceeds as if deprovision succeeded
4. Persistent side effects may remain — the actual-state adapter can detect
   drift if the resource lingers

This matches the cleanup semantics: a failed cleanup shouldn't block graph
convergence. If strict rollback is needed in the future, a `rollback-policy`
field can be added without changing the provisioner contract.

## Integration with Invalidation Engine (#281)

The invalidation engine detects which goals are invalidated and clears their
resolutions. The DS runtime's `TransitionPlanner` sees the removed nodes and
plans deprovision steps. `GoalNodeProvisioner.deprovision()` executes the
rollback steps. No coupling between the invalidation engine and the provisioner —
they communicate through the existing graph diff mechanism.

Sequence:
1. Resolution changes (e.g., provider-a → provider-b)
2. `GoalInvalidationObserver` fires `engine.invalidate()`
3. Engine cascade-invalidates dependent goals
4. Resolution store clears invalidated goals
5. `GoalPlanner.plan()` replans with new resolutions
6. `GoalGoalCompiler` compiles new graph (without invalidated goals)
7. `TransitionPlanner` diffs old vs new → plans removals for old nodes
8. `GoalNodeProvisioner.deprovision()` runs rollback steps with old outputs
9. `GoalNodeProvisioner.provision()` runs achieve steps for new nodes

## Testing

- **GoalYamlParser tests:** Parse YAML with `rollback:` block, verify
  `GoalDefinition.rollback()` populated
- **GoalGraphCompiler tests:** Verify `resolvedOutputs` populated from
  resolution store; verify empty when no resolution exists
- **GoalNodeProvisioner unit tests:**
  - Provision runs achieve steps
  - Deprovision runs rollback steps with old output variables from spec
  - Deprovision succeeds even when rollback steps fail (best-effort)
  - Deprovision with empty rollback returns success immediately
- **Integration test:** End-to-end YAML → parse → compile → deprovision →
  rollback execution with output variable substitution

## References

- `GoalYamlParser.parseAchieve()` — parsing pattern to follow
- `YamlPluginProvisioner` — existing declarative deprovision model
- `GoalNodeSpec` / `GoalGraphCompiler` — goal → DS graph compilation
- `NodeStepExecutor.executeDeprovision()` — deprovision call chain
- `GoalInvalidationEngine` — invalidation cascade (#281)
- Issue #281 — incremental goal graph (parent)
- Issue #282 — this issue
