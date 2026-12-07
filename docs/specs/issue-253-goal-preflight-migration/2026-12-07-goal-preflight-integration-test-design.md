# Goal Pre-Flight Integration Test — Design Spec

**Issue:** casehubio/casehub-desiredstate#253
**Branch:** `issue-253-goal-preflight-migration`
**Date:** 2026-12-07

## Context

The goal model provides a framework for declaring pre-flight setup chains: goals with
provides/requires/satisfied-when/achieve blocks, resolved via backward-chaining or GOAP
planning, and flattened to a step sequence via `GoalPreFlightAdapter`. The connectors repo
already uses this model — 6 Signal goal YAML files, 4 Telegram/Discord/Gmail goals, and
a `connector-lifecycle` Quarkus extension that discovers and validates goal graphs at build
time.

What's missing is an integration test proving the full pipeline works end-to-end:
YAML discovery → backward-chaining resolution → condition evaluation → pre-flight
step sequence generation.

## Scope

### In scope (desiredstate repo)

1. **Integration test** in `goal/adapter-playbook/` proving the full chain:
   - YAML goal files discovered from classpath
   - `GoalResolver` backward-chains from root goal through the dependency graph
   - `GoalStateEvaluator` marks goals as satisfied/unsatisfied
   - `GoalPreFlightAdapter` produces the correct flat step sequence (unsatisfied only)
   - Capability-based resolution with competing providers resolves by priority

2. **Test goal YAML files** — 6 Signal-shaped goals as test resources:
   - `signal-cli-installed` — leaf node, provides `command:signal-cli`, satisfied-when: `command-check`
   - `signal-cli-running` — requires `signal-cli-installed`, satisfied-when: `health-check`
   - `signal-phone-manual` — provides `signal-number`, priority 10, cost 1 (no requirements)
   - `signal-phone-from-provider` — provides `signal-number`, priority 5, cost 2, requires capability `sms/receive`
   - `sms-receive` — provides `sms`, `sms/receive`, priority 5
   - `signal-registered` — root goal, requires `signal-cli-running` + capability `signal-number`, human-gating `PROVISION_ONLY`

3. **Cross-repo issues** filed against platform (step type plugins) and connectors (lifecycle wiring)

### Out of scope

- Step type plugin implementations (json-rpc, capability-check, etc.) — platform issue
- Connector lifecycle wiring (`GoalPreFlightAdapter` integration into `DependencyResolver`) — connectors issue
- Modifying existing Signal goal YAML files in connectors repo

## Architecture

### Test module changes

`goal/adapter-playbook/pom.xml` gains two test-scoped dependencies:

```xml
<dependency>
    <groupId>io.casehub</groupId>
    <artifactId>casehub-desiredstate-goal-yaml</artifactId>
    <scope>test</scope>
</dependency>
<dependency>
    <groupId>io.casehub</groupId>
    <artifactId>casehub-desiredstate-goal-resolver</artifactId>
    <scope>test</scope>
</dependency>
```

### Test goal YAML files

Located at `goal/adapter-playbook/src/test/resources/META-INF/desiredstate/goals/`.

These mirror the Signal chain structure from connectors but use step types that don't
require plugin implementations (`command-check`, `health-check`, `process`). The test
goals use the annotation-based format (`#@goal`, `#@provides`, `#@requires`).

### Integration test class

`GoalPreFlightIntegrationTest` in `goal/adapter-playbook/src/test/java/`:

```
GoalDiscovery → List<GoalDefinition>
    → InMemoryGoalRegistry
    → GoalResolver.plan(rootGoal, registry, stateEvaluator)
    → ResolvedGoalGraph
    → GoalPreFlightAdapter.adapt(graph)
    → PreFlightSequence
```

**Test cases:**

1. **Full chain — all unsatisfied:** Resolve `signal-registered` with all goals unsatisfied.
   Verify: 6 goals resolved in dependency order, pre-flight sequence contains steps from
   all 6 goals, `signal-cli-installed` steps appear before `signal-cli-running` steps.

2. **Partial satisfaction:** Mark `signal-cli-installed` as satisfied. Verify: pre-flight
   sequence skips its steps, includes remaining 5 goals' steps.

3. **Capability resolution — priority:** With both `signal-phone-manual` (priority 10) and
   `signal-phone-from-provider` (priority 5) available, verify the resolver picks the
   higher-priority provider (manual, since no GOAP metadata drives the choice — backward
   chaining uses `findByCapability` ordering).

4. **Capability resolution — sub-qualifier:** `signal-phone-from-provider` requires
   capability `sms/receive`. Verify the sub-qualifier is threaded through resolution
   correctly.

5. **Human gating preserved:** `signal-registered` has `PROVISION_ONLY` gating. Verify
   the resolved goal carries this through to the `GoalDefinition`.

6. **Empty sequence when all satisfied:** Mark all goals as satisfied. Verify:
   `PreFlightSequence.isEmpty()`.

### GoalStateEvaluator for tests

A simple lambda-based evaluator: `goal -> satisfiedGoalNames.contains(goal.name())`.
No `ConditionProbeEvaluator` needed — the test proves the framework pipeline, not
probe execution (which is tested separately in `goal/probe/`).

## Cross-repo issues to file

### Platform — step type plugins

**Repo:** casehubio/casehub-platform
**Title:** Step type plugins for goal pre-flight: json-rpc, capability-check, field-present
**Body:** The Signal goal chain uses step types that don't have plugin implementations:
`json-rpc` (socket-based RPC), `capability-check` (runtime capability query),
`field-present` (check a field is set), `select-number` (pick from provider),
`prompt-field` (interactive field input), `wait-for-sms` (async SMS wait),
`request-intervention` (human escalation on failure). These need `Definition`
implementations registered in `PluginRegistry`.

### Connectors — lifecycle wiring

**Repo:** casehubio/connectors
**Title:** Wire GoalPreFlightAdapter into connector lifecycle
**Body:** The connector lifecycle currently uses `DependencyResolver` +
`ConnectorManifest.setupPlaybook` for setup sequencing. The goal model provides a
richer resolution mechanism (backward chaining, capability resolution, condition probes).
Wire `GoalPreFlightAdapter` as the setup path when goal YAML files are present on the
classpath, falling back to the existing `setup-playbook` path when they aren't.
`ConnectorLifecycleProcessor.discoverGoals()` already discovers goals — the wiring
needs to route through `GoalResolver` → `GoalPreFlightAdapter` instead of the
playbook reference.

## References

- `goal/adapter-playbook/src/main/java/.../GoalPreFlightAdapter.java` — existing adapter
- `goal/resolver/src/main/java/.../GoalResolver.java` — backward-chaining + GOAP planner
- `goal/yaml/src/main/java/.../GoalDiscovery.java` — classpath YAML discovery
- `goal/yaml/src/main/java/.../GoalYamlParser.java` — annotation-based YAML parser
- `goal/probe/src/main/java/.../ConditionProbeEvaluator.java` — probe bridge
- `connectors/chat-signal/src/main/resources/META-INF/desiredstate/goals/` — real Signal goals
- `connectors/connector-lifecycle/src/main/java/.../ConnectorLifecycleProcessor.java` — build-time discovery
- `connectors/connectors-api/src/main/java/.../DependencyResolver.java` — current resolution path
