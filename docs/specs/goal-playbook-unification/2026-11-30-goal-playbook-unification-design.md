# Unified Goal/Playbook Model

**Date:** 2026-11-30
**Status:** Draft
**Scope:** Cross-project (platform, desiredstate, connectors)

## Motivation

Three CaseHub projects converge on the same problem from different angles:

- **Connectors** needs declarative, goal-driven setup with backward chaining, human intervention,
  and dynamic provider resolution — but shouldn't depend on the full engine tier.
- **Desiredstate** has a reconciliation runtime (loop, fault policy, drift detection) but its plugin
  YAML surface duplicates platform infrastructure rather than building on it.
- **Platform** has a rich YAML playbook system (Walker, `@Plugin` steps, `#@` annotations, schema
  capabilities, modules, coordination primitives) that neither desiredstate nor connectors fully
  leverages.

Each project has built partial solutions independently: connectors has `ConnectorManifest` +
`DependencyResolver` + setup playbooks; desiredstate has `PluginParser` + `PluginModel` +
`DesiredStatePrimitiveRegistrar`; platform has the step/playbook infrastructure underneath both.

This design unifies them: **desired-state as a playbook capability** — a schema extension that
layers goal-driven planning onto the platform's existing YAML language. One goal model, three
execution modes, no duplication.

Prior art validates the approach: the CaseHub engine already has a proven GOAP planner (`@Goal`,
`@Effect`, `@Cost`, `PlanningMode.GOAP`). Embabel (Rod Johnson, Spring creator) independently
built the same concept for JVM AI agents. The arXiv declarative LLM workflow DSL showed 67%
development time reduction vs imperative approaches. The Kubernetes operator pattern established
desired-state reconciliation as the industry standard for infrastructure convergence.

What's novel here is the combination: goal-oriented planning + reconciliation loops + playbook
step execution in a single layered system, domain-agnostic, with three execution modes from the
same goal model.

## Driving Use Case

An agent says "set up Signal." The system needs to:

1. Check signal-cli is installed — install it if not (platform-specific: brew vs apt)
2. Check signal-cli daemon is running — start it if not
3. Check SMS receive capability is available — set up Numbrrs first if not
4. Register phone number — handle CAPTCHA if it appears
5. Receive SMS verification code via Numbrrs
6. Verify the code
7. Mark Signal READY

This is a chain of goals with conditions, dependencies, side effects, platform branching, dynamic
provider resolution, and human intervention. Today's playbook language can do steps 4-7 but not
1-3 (which require backward chaining and condition probes).

## Architecture

### Desired-State as a Playbook Capability

`desired-state` is a `PlaybookSchemaDescriptor` capability — the same mechanism as `orchestration`,
`correlation`, or `mcp-invoke`. It gates goal-specific `@Plugin` step types and activates
goal-related `#@` annotation processing.

```java
PlaybookSchemaDescriptor.domain("connector-setup", "server",
    Set.of("desired-state", "condition-probes"))
```

A playbook **without** the `desired-state` capability is today's imperative step sequence.
A playbook **with** it gains: goal declarations, condition probes, backward chaining, capability
resolution — plus all existing playbook features (decorators, control flow, variables, modules,
for-each, coordination primitives).

### Layer Diagram

```
Domain schemas (connector-setup, ops-infra, ai-orchestration)
  |
  v
PlaybookSchemaDescriptor + capabilities
  |
  +--> "desired-state" capability
  |      |
  |      +--> #@ goal annotations (#@goal, #@satisfied-when, #@provides, #@requires)
  |      +--> @Plugin condition probe steps (command-check, health-check, capability-check, ...)
  |      +--> GoalPlanner SPI (backward chaining resolver)
  |      +--> Optional GOAP fields (#@effect, #@cost, #@benefit — ignored by simple resolver)
  |
  +--> Existing capabilities (steps, control-flow, decorators, orchestration, ...)
         |
         +--> Walker, VariableResolver, ConditionEvaluator, StepRunner, ...
```

### YAML Goal Declarations

Goals are expressed within the playbook format using `#@` annotations and platform's existing
vocabulary:

```yaml
playbook: "1.0"
schema: connector-setup
---
name: Signal registration
#@requires(signal-cli-running, sms-receive)

steps:
  - json-rpc:
      url: http://localhost:7583/api/v1/rpc
      method: register
      params:
        account: "${params.number}"
    on-failure:
      intervention:
        reason: "Signal registration blocked — possible CAPTCHA"
    capture: register-result

  - wait-for-sms:
      to: "${params.number}"
      pattern: "Signal.*?(\\d{3}-\\d{3})"
      timeout: 120s
    capture: verification

  - json-rpc:
      url: http://localhost:7583/api/v1/rpc
      method: verify
      params:
        account: "${params.number}"
        verificationCode: "${verification.code}"
```

Goal definitions (separate files or inline):

```yaml
#@goal(signal-cli-installed)
#@description("signal-cli binary available on PATH")
#@provides(command: signal-cli)

#@satisfied-when
- command-check:
    command: signal-cli --version

#@achieve
- when: ${platform.os} == 'macos'
  process:
    command: brew
    args: [install, signal-cli]
- when: ${platform.os} == 'linux'
  process:
    command: apt
    args: [install, -y, signal-cli]

#@on-failure
#@retry(2)
#@escalate(intervention)
```

```yaml
#@goal(signal-cli-running)
#@description("signal-cli daemon accepting JSON-RPC connections")
#@requires(signal-cli-installed)

#@satisfied-when
- health-check:
    url: http://localhost:7583/api/v1/rpc

#@achieve
- ensure-running:
    command: signal-cli daemon --tcp
    health: http://localhost:7583/api/v1/rpc
    timeout: 10s
```

```yaml
#@goal(sms-receive)
#@description("SMS receive capability available from any provider")

#@satisfied-when
- capability-check:
    name: sms
    sub: [receive]
    status: READY
```

Key properties of the YAML surface:

- Goals use the same decorator vocabulary as playbook steps (`timeout:`, `retry:`, `when:`,
  `for-each:`, `capture:`, etc.)
- Achieve blocks get full Walker control flow (if/else, match, parallel, try/catch)
- Variable resolution (`${platform.os}`, `${params.number}`, `${result.*}`) works identically
- Modules can wrap reusable goal definitions with typed parameters and outputs
- `#@` annotations are open-ended — adding `#@effect`, `#@cost`, `#@benefit` for GOAP is
  non-breaking

### Java Annotation Surface

Parallel to YAML, for Java-heavy consumers:

```java
@Goal("signal-cli-installed")
@Provides(command = "signal-cli")
@SatisfiedWhen(step = "command-check", params = @Params(command = "signal-cli --version"))
public class SignalCliInstalledGoal {

    @Achieve
    @When("${platform.os} == 'macos'")
    public void installMac() { /* or reference @Plugin step */ }

    @Achieve
    @When("${platform.os} == 'linux'")
    public void installLinux() { /* or reference @Plugin step */ }
}
```

Both surfaces compile to the same `GoalDefinition` model types.

### Condition Probe Steps

Condition types are `@Plugin` step types gated by the `condition-probes` capability — not a
fixed enum. Each returns boolean (satisfied or not).

Built-in condition probes:

| Step type | Checks | Returns |
|---|---|---|
| `command-check` | Runs command, checks exit code 0 | boolean |
| `health-check` | HTTP GET/POST, checks 2xx | boolean |
| `capability-check` | Registry has READY provider for capability | boolean |
| `config-check` | Config property exists and non-empty | boolean |
| `file-check` | File/directory exists | boolean |
| `process-check` | Named process is running | boolean |
| `port-check` | TCP port is listening | boolean |

New condition types are added by implementing `@Plugin` records with `capability = "condition-probes"`.
No code changes to the goal system required.

## Module Structure

New modules in the desiredstate repo:

```
goal/
  core/           casehub-desiredstate-goal-core
                  Pure Java. GoalDefinition, GoalRegistry, GoalPlanner SPI,
                  ResolvedGoalGraph. Optional GOAP fields (GoalEffect, GoalCost).
                  Depends on yaml-plugin-api (step Action/Result contracts).
                  No CDI, no Spring, no desiredstate-api.
                  Note: the yaml-plugin-api dependency couples goal-core to the
                  platform step SPI. This is a conscious trade-off — the SPI is
                  small and stable. If engine integration later needs a step-free
                  goal-core, the condition/action contracts can be abstracted behind
                  a goal-core-owned interface with a yaml-plugin-api adapter.

  resolver/       casehub-desiredstate-goal-resolver
                  Simple backward-chaining GoalPlanner implementation.
                  Capability resolution, condition evaluation, graph construction.
                  Ignores GOAP fields (cost, effects).

  runtime/        casehub-desiredstate-goal
                  Quarkus CDI wiring. CdiGoalRegistry, CDI bridges.

  runtime-spring/ casehub-desiredstate-goal-spring
                  Spring @AutoConfiguration.

  yaml/           casehub-desiredstate-goal-yaml
                  YAML goal parser. Uses platform Walker for step resolution.
                  Registers PlaybookSchemaDescriptor with desired-state capability.

  annotations/    casehub-desiredstate-goal-annotations
                  @Goal, @SatisfiedWhen, @Achieve, @Provides, @Requires.
                  Jandex scanning -> GoalDefinition.

  adapter-ds/     casehub-desiredstate-goal-adapter
                  GoalCompiler<ResolvedGoalGraph> — converts resolved goals
                  into DesiredStateGraph. Step-backed provisioner and
                  actual-state adapter.

  adapter-playbook/ casehub-desiredstate-goal-playbook
                  Playbook pre-flight adapter — converts resolved goals
                  into one-shot step sequence.
```

### Dependency Flow

```
platform yaml-plugin-api (step SPI)
         ^
    goal/core (pure model + GoalPlanner SPI)
      ^              ^
 goal/resolver    goal/yaml         goal/annotations
 (simple planner) (YAML parser)     (Java annotations)
      ^              ^                    ^
 goal/adapter-ds  goal/adapter-playbook
 (-> DesiredStateGraph)  (-> pre-flight steps)
```

Connectors depends on `goal/core` + `goal/adapter-playbook`.
Desiredstate's reconciliation runtime depends on `goal/core` + `goal/adapter-ds`.
Neither consumer sees the other's types.

### Engine GOAP Integration — Classpath-Activated Planner Swap

The `GoalPlanner` SPI follows desiredstate's established `@DefaultBean` / classpath-activation
pattern (same as `SimpleTransitionExecutor` → `CaseTransitionExecutor`, `NoOpHumanNodeHandler` →
`WorkItemHumanNodeHandler`):

```
goal/core (GoalPlanner SPI — foundation-tier)
  ^                         ^
goal/resolver             engine-goal-adapter (new engine module)
@DefaultBean              @ApplicationScoped (displaces @DefaultBean)
(backward chaining)       (A*, cost optimisation, PlanningMode.ADAPTIVE)
```

```java
// goal/core — the SPI
public interface GoalPlanner {
    ResolvedGoalGraph plan(String targetGoal, GoalRegistry registry, ActualState state);
}

// goal/resolver — ships as default, foundation-tier
@DefaultBean @ApplicationScoped
public class BackwardChainingGoalPlanner implements GoalPlanner { ... }

// engine-goal-adapter — classpath-activated, displaces default
@ApplicationScoped
public class EngineGoalPlanner implements GoalPlanner {
    // Uses engine's GOAP: A*, cost optimisation, @Effect matching
    // Reads #@effect, #@cost, #@benefit from GoalDefinition optional metadata
    // Falls back to backward chaining for goals without GOAP annotations
}
```

**This solves a key gap in the YAML end-to-end story.** Engine's GOAL system was previously
Java-only (`@Goal`, `@Effect`, `@Cost` annotations). With this design, YAML-only users gain
access to the full GOAP capabilities via `#@effect`, `#@cost`, `#@benefit` annotations —
no Java required. The engine-goal-adapter reads these from `GoalDefinition.metadata()` and
feeds them to the existing GOAP planner.

Activation is a single dependency change:

| Classpath | Planner | GOAP annotations |
|---|---|---|
| `goal/resolver` only | `BackwardChainingGoalPlanner` | Ignored (harmless metadata) |
| `goal/resolver` + `engine-goal-adapter` | `EngineGoalPlanner` | Active — A*, cost, effects |

No YAML changes, no migration. The same goal definitions work with both planners. Domains
start with the simple resolver and add the engine adapter when they need cost-aware planning.

The engine-goal-adapter module lives in the engine repo (orchestration-tier), depending on
`goal/core` (foundation-tier). This preserves the tier boundary — desiredstate never depends
on engine, engine depends on desiredstate's goal SPI.

> **Update (engine#1420):** desiredstate already depends on engine through `engine-adapter`
> (`casehub-desiredstate-engine`), so placing the adapter in engine created a repository-level
> cycle. The adapter now lives in desiredstate as `goal/adapter-engine`
> (`casehub-desiredstate-goal-engine`, package `io.casehub.desiredstate.goal.engine`), next to
> the other goal adapters. Activation is unchanged: add that dependency to swap in `EngineGoalPlanner`.

## Unified Planning

Goal resolution is a phase of the existing planning loop, not a separate system. The
`ReconciliationLoop` already implements the pattern:

1. **Evaluate** — `ActualStateAdapter.readActual()`. Goals add: condition probes determine
   whether goals are satisfied.
2. **Plan** — `TransitionPlanner.plan()`. Goals add: backward chaining discovers goals
   dynamically. State changes from previous ticks may have satisfied conditions that reveal
   or remove goals.
3. **Execute** — `TransitionExecutor.execute()`. Goals add: achieve blocks are provisioner
   actions.
4. **Loop** — or stop if one-shot.

Achievement IS execution. Re-evaluation IS the next tick. One planning system, not two.

The key difference from static graph planning: the goal model allows **state changes during
the process of planning**. Achieving one goal (installing signal-cli) changes what's available,
which may satisfy conditions for other goals (signal-cli-running becomes achievable). The
reconciliation loop handles this naturally — each tick re-evaluates conditions against current
actual state.

Design principle: **level-triggered, not edge-triggered** (same as Kubernetes). The system
evaluates current state each tick, not reacting to change events. Even if events are missed,
the system converges.

## Three Execution Modes

The same goal model supports three execution behaviours:

| Mode | When | Behaviour | End condition |
|---|---|---|---|
| **One-shot** | Playbook pre-flight, connectors setup | Resolve once, achieve all goals, produce output, stop | All goals satisfied |
| **Continuous** | Infrastructure ops, reconciliation | Keep goals satisfied over time — drift detection, fault escalation, re-achievement | Never (or explicit stop) |
| **Orchestration** | AI pipelines, service coordination | Coordinate LLMs/services in goal-driven order, produce output, stop | All goals satisfied, output captured |

Mode 3 is structurally mode 1 with richer coordination (barriers, signals, parallel branches,
capture/variable flow). The difference is execution intent and which schema capabilities are
enabled:

- One-shot: `desired-state` + `condition-probes`
- Continuous: `desired-state` + `condition-probes` (+ reconciliation loop activation)
- Orchestration: `desired-state` + `condition-probes` + `orchestration` + `mcp-invoke`

### Orchestration Example

```yaml
playbook: "1.0"
schema: ai-orchestration
---
name: Translate and validate

#@goal(summary)
#@satisfied-when
- has-output: summary-text
#@achieve
- agent-session:
    model: claude
    prompt: "Summarize: ${params.document}"
  capture: summary-text

#@goal(translation)
#@requires(summary)
#@satisfied-when
- has-output: translated-text
#@achieve
- agent-session:
    model: gpt-4
    prompt: "Translate to ${params.target-lang}: ${summary-text.content}"
  capture: translated-text

#@goal(validated-output)
#@requires(translation)
#@satisfied-when
- validation-check:
    text: ${translated-text.content}
    rules: ${params.validation-rules}
#@achieve
- mcp-call:
    server: validator
    tool: validate
    params:
      text: ${translated-text.content}
```

### Ops Example (Continuous)

```yaml
playbook: "1.0"
schema: ops-infra
---
name: Production stack
#@requires(vpc, database)

#@goal(vpc)
#@satisfied-when
- terraform-state:
    type: aws_vpc
    id: main-vpc
#@achieve
- terraform-apply:
    type: aws_vpc
    spec:
      cidr_block: "10.0.0.0/16"

#@goal(web-server)
#@requires(vpc)
for-each: ${config.web-servers}
#@satisfied-when
- health-check:
    url: http://${each.ip}:8080/health
#@achieve
- when: ${each.provider} == 'aws'
  terraform-apply:
    type: aws_instance
    spec:
      ami: ${each.ami}
      instance_type: ${each.type}
- when: ${each.provider} == 'azure'
  terraform-apply:
    type: azurerm_virtual_machine
    spec:
      size: ${each.size}
```

## Goal Discovery and Registry

### Discovery

Goal definition files are discovered via classpath scan at `META-INF/desiredstate/goals/*.yaml`
— one goal per file, mirroring existing patterns (one plugin per YAML, one bridge per YAML).

Annotation-declared goals (`@Goal` classes) are discovered via Jandex index scan, same as
`@DesiredState` and `@NodeTypeId` today.

### Naming and Conflicts

Goal names are globally unique. Duplicate names from different classpath sources cause a
build-time error (Quarkus deployment) or startup error (Spring auto-config) with both sources
identified. Namespacing via dotted names (e.g., `connectors.signal-cli-installed`) is recommended
for cross-module goals.

### Registry Scope

The `GoalRegistry` is application-scoped (one per deployment). Per-tenant isolation is handled
at the execution layer (same goal definitions, different actual state per tenant), consistent
with how `DesiredStateGraph` and `ReconciliationLoop` scope today.

## Goal Resolution Algorithm

The backward-chaining resolver is a single-class implementation:

```
resolve(targetGoal, registry, actualState):
  0. Initialize visited = empty set (cycle detection)
  1. Look up targetGoal in GoalRegistry
  2. If targetGoal in visited: error — circular dependency
     (report the full cycle chain for diagnostics)
  3. Add targetGoal to visited
  4. Evaluate satisfied-when conditions against actualState
     - If satisfied: return (goal already met, no action needed)
  5. For each requires entry:
     a. Named dependency (requires: signal-cli-running)
        -> Look up goal by name, recurse with visited
     b. Capability query (requires: capability: sms/receive)
        -> Query registry for goals that provide this capability
        -> Rank by #@priority(N) (highest wins), declaration order as tiebreaker
        -> Pick first available (condition-satisfied or achievable)
        -> Recurse on selected provider's goal with visited
  6. Add goal to ResolvedGoalGraph with:
     - Condition probes as actual-state check
     - Achieve steps as provisioner action
     - Dependency edges from requires resolution
  7. Return ResolvedGoalGraph
```

Complexity: O(G) where G is the number of goals in the transitive closure. No combinatorial
search — each goal's requires edges tell you exactly what's needed. Cycle detection adds O(1)
per goal via the visited set.

For capability queries with multiple providers, the resolver ranks by `#@priority(N)` annotation
on the provider's `#@provides` declaration (highest wins, declaration order as tiebreaker).
Domains needing cost-sensitive selection upgrade to the engine's GOAP planner.

### Achievement Failure

When a goal's achieve steps succeed but `satisfied-when` still returns false on re-check,
this is an **achievement failure** — distinct from drift (where a previously-satisfied goal
regresses). The adapter maps this to `FaultType.ACHIEVEMENT_FAILED`, which triggers the goal's
`#@fault-policy` or the domain's default fault policy. This prevents silent loops where a goal
is endlessly re-achieved without converging.

## Desiredstate Plugin YAML Consolidation

As part of this work, desiredstate's existing plugin YAML surface adopts platform infrastructure
it currently duplicates:

| Current (parallel) | Target (platform-integrated) |
|---|---|
| `PluginParser.parseSteps()` — flat PluginStep only | Platform `Walker` — full control flow |
| Manual `Definition.of()` for 4 primitives | `@Plugin` records with APT code generation |
| Own variable handling for `${spec.*}` | `DomainVariableSource` contributing `spec` prefix |
| Own document format with 7 fixed sections | `ModuleBridge<T>` or `PlaybookSchemaDescriptor` |

The existing plugin YAML surface continues to work (additive change). The goal playbook
capability is a new surface alongside it, not a replacement.

## Preserving Existing Runtime Semantics

The goal-to-DesiredStateGraph adapter must map all existing runtime concepts:

| Runtime concept | Goal YAML mechanism | Adapter mapping |
|---|---|---|
| Ordering constraints | `#@order-before(database)` | `OrderingConstraint(before, after)` |
| Target status | `#@target(suspended)` | `TargetStatus.SUSPENDED` on `DesiredNode` |
| Human gating | `#@human-gating(provision)` | `HumanGating.PROVISION_ONLY` |
| Fault policy | `#@fault-policy(retry: 3, escalate: review)` | `ThresholdFaultPolicy` with tiers |
| For-each cardinality | `for-each: ${config.servers}` | N `DesiredNode` instances, each with own spec |
| Conditional achieve | `when:` guards in achieve block | Per-instance branching via `ConditionEvaluator` |
| Plan approval | `#@approval-required` | `PlanApprovalPolicy` activation |
| Cross-domain | `#@domain(networking)` | `DomainId` for composition engine |
| Drift detection | `satisfied-when` re-evaluated each tick | `ActualStateAdapter` returning DRIFTED |
| Capability resolution | `requires: capability: sms/receive` | Dynamic `Dependency` edges |

## Integration Testing

Explicit integration tests for every mapping above, using the existing `testing/` mock SPIs:

1. **Ordering constraints** — goals with `#@order-before` produce correct BFS layer ordering
2. **Target status** — goals with `#@target(suspended)` transition through suspend path
3. **Human gating** — goals with `#@human-gating(provision)` route to HumanNodeHandler
4. **Fault policy** — goals with `#@fault-policy` escalate at declared thresholds
5. **For-each cardinality** — goals with `for-each` expand to N graph nodes
6. **Conditional achieve** — `when:` guards select correct branch per instance
7. **Plan approval** — approval-gated goals go through PlanApprovalGate lifecycle
8. **Cross-domain composition** — multi-domain goals compose via CrossDomainCompositionEngine
9. **Drift detection** — satisfied goal drifts, reconciliation re-achieves
10. **Capability resolution** — resolver finds provider dynamically, plans dependency first
11. **One-shot execution** — goal graph resolves and achieves in single pass
12. **State changes during planning** — achieving goal A satisfies condition for goal B
13. **Platform YAML features** — retry, timeout, parallel, try/catch work in achieve blocks
14. **Cycle detection** — circular goal dependencies produce clear error with cycle chain
15. **Achievement failure** — achieve succeeds but condition still false → `ACHIEVEMENT_FAILED` fault
16. **Capability priority** — `#@priority(N)` on providers determines resolution order
17. **Duplicate goal names** — two goals with same name from different sources → build error

## References

- CaseHub engine GOAP planner: `@Goal`, `@Effect`, `@Cost`, `PlanningMode.GOAP`
- Platform YAML infrastructure: `Walker`, `AnnotationParser`, `PlaybookSchemaDescriptor`,
  `PlaybookCapabilities`, `SchemaFilteredRegistry`, `@Plugin`, `VariableResolver`,
  `DomainVariableSource`, `ForEachExpander`, `ConditionEvaluator`, `ModuleBridge<T>`
- Connectors: `ConnectorManifest`, `DependencyResolver`, setup playbooks,
  `ProviderCredentialFacade`, `ConnectorLifecycleProcessor`
- Desiredstate existing surfaces: annotations/, yaml/, ts-dsl/, plugin/, bridge/
- Embabel Agent Framework (Rod Johnson) — independent JVM GOAP validation:
  https://docs.embabel.com/embabel-agent/guide/1.5.4-SNAPSHOT/
- Declarative Language for LLM-Powered Agent Workflows (arXiv, Dec 2025):
  https://arxiv.org/html/2512.19769v1
- Declarative vs Imperative Agent Orchestration (Zylos Research, Jul 2026):
  https://zylos.ai/research/2026-07-01-declarative-vs-imperative-agent-workflow-orchestration/
- Intent-Based Networking with GitOps/Nephio (arXiv):
  https://arxiv.org/html/2509.13901
- Kubernetes Reconciliation Patterns:
  https://hkassaei.com/posts/kubernetes-and-reconciliation-patterns/
- Connectors requirements document (pasted in conversation, 2026-11-30)
- Design decisions: `.notes/specs/goal-playbook-unification/decisions.md` (D1-D9)
