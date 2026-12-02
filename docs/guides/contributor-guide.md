# casehub-desiredstate -- Contributor Guide

> Internals, architecture, and extension points for platform builders working on the desired-state runtime itself.

**GitHub:** [casehubio/casehub-desiredstate](https://github.com/casehubio/casehub-desiredstate)

---

## Full Module Structure

| Module | artifactId | Root package | Contents |
|--------|-----------|-------------|----------|
| `api/` | `casehub-desiredstate-api` | `io.casehub.desiredstate.api` | Core SPIs and domain types. Pure Java + Mutiny `provided`. No CDI, no framework. Contains: `DesiredStateGraph`, `DesiredNode`, `GoalCompiler`, `NodeProvisioner`, `ActualStateAdapter`, `FaultPolicy`, `EventSource`, `TransitionExecutor`, `HumanNodeHandler`, `PendingApprovalHandler`, `SituationRecompiler`, `GlobalReconciliationListener`, `ReconciliationListener`, `FaultCountStore`, `ConfigurationRetriever`, `ConfigurationAdapter`, `CompletionCondition`, `ThresholdFaultPolicy`, `InMemoryFaultCountStore`, `ReconciliationStateStore`, `InMemoryReconciliationStateStore`, sealed types (`GraphMutation`, `CompilationResult`, `StepOutcome`, `ProvisionResult`, `DeprovisionResult`, `ApprovalCheckResult`), `GraphMutations` utility, value types (`NodeId`, `NodeType`, `Dependency`, `HumanGating`, `StepAction`, `FaultType`, `NodeStatus`), CloudEvent data records. |
| `runtime/` | `casehub-desiredstate` | `io.casehub.desiredstate.runtime` | CDI runtime: `ImmutableDesiredStateGraph`, `DefaultDesiredStateGraphFactory`, `TransitionPlanner`, `ReconciliationLoop` (with `Builder`), `NodeStepExecutor`, `SimpleTransitionExecutor`, `ParallelTransitionExecutor`, `StatefulNodeProvisioner`, `TransitionActionHandler`, `FaultPolicyEngine`, `LifecycleManager`, `DefaultNodeProvisionerRouter`, `CdiNodeProvisionerRouter` (`@DefaultBean`), `StatefulNodeProvisionerRouter` (lifecycle-aware), `CdiTransitionActionHandler`, `DefaultActualStateAdapterRouter`, `CdiActualStateAdapterRouter`, `DefaultMergedEventSource`, `CdiMergedEventSource`, `DefaultFaultCountStore`, `DefaultReconciliationStateStore`, `FaultCountEvictionListener`, `ReconciliationEventEmitter`, `SituationRecompilerEngine`, `CbrFaultPolicy`, `CbrSituationRecompiler`, `CbrProposalTracker`, `GraphDiff`, `DesiredStatePreferenceKeys`. Composition subpackage (`runtime.composition`): `CrossDomainCompositionEngine`, `DomainRegistration`, `DomainPhaseState`, `TenantCompositionState`, `DomainNodeSpec`, `DomainNodeProvisioner`, `DomainActualStateAdapter`. NoOp defaults: `NoOpHumanNodeHandler`, `NoOpPendingApprovalHandler`, `NoOpConfigurationRetriever`, `NoOpConfigurationAdapter`. `@ApplicationScoped` beans. OpenTelemetry instrumented. |
| `testing/` | `casehub-desiredstate-testing` | `io.casehub.desiredstate.testing` | `MockNodeProvisioner`, `MockActualStateAdapter`, `MockPendingApprovalHandler`, `MockTransitionExecutor`, `MockConfigurationRetriever`, `MockConfigurationAdapter`, `CannedEventSource`, `TestTimeouts`. Test scope only. |
| `engine-adapter/` | `casehub-desiredstate-engine` | `io.casehub.desiredstate.engine` | `CaseTransitionExecutor` displaces `SimpleTransitionExecutor`. `TransitionWorkflowGenerator` generates Serverless Workflow 1.0 definitions. `DesiredStateDispatch` registers `desiredstate:dispatch` via `CallableDispatchRegistry` and handles full PendingApproval lifecycle within workflow steps. `DesiredStateReplanDispatch` registers `desiredstate:replan` for RAS-triggered situation response via `SituationRecompilerEngine`. `DesiredStateExecutionRegistry` tracks per-execution graph/tenancy context and active case IDs. `DesiredStateExecutionContext` record. CTE pre-filters approval-gated nodes before case creation. |
| `work-adapter/` | `casehub-desiredstate-work` | `io.casehub.desiredstate.work` | `WorkItemPendingApprovalHandler` -- WorkItem-backed approval lifecycle via `WorkItemCreator` SPI. Classpath-activated, displaces `NoOpPendingApprovalHandler`. |
| `ras-adapter/` | `casehub-desiredstate-ras` | `io.casehub.desiredstate.ras` | `NodeFaultGanglion` (NODE_FAULTED -> detected, NODE_RECOVERED -> anti), `PersistentDriftGanglion` (persistent drift detection), `DesiredStateSituationDefinitionProvider` (3 situations: repeated-failure via Streak(3), persistent-drift via Count(3), zone-degradation via Rate(60%, 10)), `DesiredStateCorrelationKeyExtractor` (extracts `parentNodeId` for zone-level aggregation). |
| `goal/core/` | `casehub-desiredstate-goal-core` | `io.casehub.desiredstate.goal` | `GoalDefinition`, `GoalPlanner` SPI, `GoalRegistry`, `GoalStateEvaluator`, `ResolvedGoalGraph`, `GoalRequirement` (sealed: `Named`/`Capability`), `ConditionProbe`, `AchieveAction`, `InMemoryGoalRegistry`, `GoalPlanningException`. Pure Java. |
| `goal/resolver/` | `casehub-desiredstate-goal-resolver` | `io.casehub.desiredstate.goal.resolver` | `BackwardChainingGoalPlanner` — default `GoalPlanner` implementation. |
| `goal/yaml/` | `casehub-desiredstate-goal-yaml` | `io.casehub.desiredstate.goal.yaml` | `GoalYamlParser` (Jackson YAML → `GoalDefinition`), `GoalDiscovery` (classpath scanning of `META-INF/desiredstate/goals/`). |
| `goal/annotations/` | `casehub-desiredstate-goal-annotations` | `io.casehub.desiredstate.goal.annotations` | `@Goal`, `@Provides`, `@Requires`, `@SatisfiedWhen`, `@Achieve`, `GoalAnnotationScanner`. |
| `goal/adapter-ds/` | `casehub-desiredstate-goal-adapter-ds` | `io.casehub.desiredstate.goal.adapter.ds` | `GoalGraphCompiler` — compiles `GoalDefinition` graph into `DesiredStateGraph`. |
| `goal/adapter-playbook/` | `casehub-desiredstate-goal-adapter-playbook` | `io.casehub.desiredstate.goal.adapter.playbook` | `GoalPreFlightAdapter` — compiles goal graph into `PreFlightSequence`. |
| `goal/adapter-engine/` | `casehub-desiredstate-goal-engine` | `io.casehub.desiredstate.goal.engine` | `EngineGoalPlanner` — classpath-activated `GoalPlanner` using engine GOAP A* search; displaces `BackwardChainingGoalPlanner`. Moved from engine `goal-adapter` to break the engine ↔ desiredstate repository cycle (engine#1420). |
| `goal/probe/` | `casehub-desiredstate-goal-probe` | `io.casehub.desiredstate.goal.probe` | `ConditionProbeEvaluator` — bridges `GoalStateEvaluator` to `@Plugin` step execution via `PluginRegistry`. |
| `goal/runtime/` | `casehub-desiredstate-goal-runtime` | `io.casehub.desiredstate.goal.runtime` | CDI `@DefaultBean` producers for `GoalPlanner`, `GoalRegistry`, `GoalStateEvaluator`. Startup YAML discovery. `PlaybookSchemaDescriptor` registration. |
| `goal/runtime-spring/` | `casehub-desiredstate-goal-spring` | `io.casehub.desiredstate.goal.spring` | Spring `@AutoConfiguration` — `@Bean @ConditionalOnMissingBean` mirrors of CDI runtime. `GoalRegistryPopulator` via `SmartInitializingSingleton`. |
| `bridge/api/` | `casehub-desiredstate-bridge-api` | `io.casehub.desiredstate.bridge` | Bridge SPI: `BridgeProvider`, `PlanCapable`, `SuspendCapable`, `ImportCapable`, `BridgeConnector`, `BridgeOperation`, request/response types (`BridgeRequest`, `BridgeResult`, `BridgeImportResult`, `BridgeStateResult`, `BridgePlan`), `BridgeNodeSpec`, descriptor records (`BridgeDescriptor`, `BridgeTypeDescriptor`, `BridgeLifecycleConfig`), enums (`BridgeErrorCategory`, `ChangeAction`, `LifecycleMode`). |
| `bridge/runtime/` | `casehub-desiredstate-bridge` | `io.casehub.desiredstate.bridge.runtime` | `BridgeProvisioner` (adapts `BridgeProvider` to `NodeProvisioner`, supports `PlanCapable`/`SuspendCapable`/`ImportCapable` mixins), `BridgeActualStateAdapter` (manifest-driven state mapping), `BridgeDiscovery` (manifest → `BeanRegistration`), `BridgeManifestParser` (YAML → `BridgeDescriptor`). |
| `bridge/deployment/` | `casehub-desiredstate-bridge-deployment` | `io.casehub.desiredstate.bridge.deployment` | Quarkus build extension: `META-INF/desiredstate/bridges/*.yaml` discovery, `BridgeRecorder`, synthetic bean registration, native image resource registration. |
| `bridge/spring/` | `casehub-desiredstate-bridge-spring` | `io.casehub.desiredstate.bridge.spring` | Spring `@AutoConfiguration` — classpath bridge YAML discovery, `BridgeDiscovery` bean registration via `SmartInitializingSingleton`. |
| `bridge/testing/` | `casehub-desiredstate-bridge-testing` | `io.casehub.desiredstate.bridge.testing` | `MockBridgeProvider` (with fault injection), `MockPlanCapableBridgeProvider`, `MockSuspendCapableBridgeProvider`, `MockImportCapableBridgeProvider`, TCK contract tests (`BridgeProviderContractTest`, `PlanCapableContractTest`, `SuspendCapableContractTest`, `ImportCapableContractTest`), `BridgeTestExtension` (JUnit5). Test scope only. |
| `bridge/ansible/` | `casehub-desiredstate-bridge-ansible` | `io.casehub.desiredstate.bridge.ansible` | `AnsibleBridgeProvider` (`BridgeProvider` + `ImportCapable` + `PlanCapable`), `AnsibleManifestExtensionParser`, `PlaybookGenerator`, `AnsibleOutputParser`, `InventoryGenerator`, `AnsibleProcess` (temp file security), `AnsibleErrorClassifier`. CLI-based module execution via `ansible-playbook` with JSON callback. |
| `bridge/terraform/` | `casehub-desiredstate-bridge-terraform` | `io.casehub.desiredstate.bridge.terraform` | `TerraformBridgeProvider` (`BridgeProvider` + `PlanCapable` + `ImportCapable`), `TenantProviderRegistry` (per-tenant process pooling), `ProviderProcessManager` (binary lifecycle + gRPC), `GoPluginHost` (go-plugin handshake, mTLS, Unix domain socket), `TerraformProtocol`/`TerraformProtocolFactory` (v5/v6), `CtyDecoder`/`CtyEncoder` (cty↔Java msgpack), `SchemaTranslator`, `SchemaCache`, `ProviderRegistryClient` (download + SHA256 + GPG verification), `TerraformErrorClassifier`. |
| `persistence-jpa/` | `casehub-desiredstate-persistence-jpa` | `io.casehub.desiredstate.persistence.jpa` | `JpaFaultCountStore` -- JPA-backed `FaultCountStore` with Flyway migration V1. `FaultCountEntity` with composite key `(namespace, tenancy_id, node_id)`. `JpaReconciliationStateStore` -- JPA-backed `ReconciliationStateStore` with Flyway migration V2. Stores serialized `DesiredStateGraph` as JSON per tenant for orphan spec resolution across restarts. `ReconciliationStateEntity` with `tenancy_id` PK. `GraphSerializer` (package-private) handles Jackson ser/deser with FQCN discriminator for polymorphic `NodeSpec`. Portable SQL (H2 MODE=PostgreSQL + PostgreSQL). Tier 2 in CDI priority ladder -- classpath-activated, displaces `@DefaultBean` fallbacks. |
| `examples/dungeon/` | `casehub-desiredstate-example-dungeon` | `io.casehub.desiredstate.example.dungeon` | Dungeon domain: rooms, creatures, traps as nodes; `GoblinProvisioner`, `HeroRaidFaultPolicy`, `DungeonGoalCompiler`, `DungeonVisualizer`. |
| `examples/pipeline/` | `casehub-desiredstate-example-pipeline` | `io.casehub.desiredstate.example.pipeline` | Data pipeline: medallion-layered (Bronze/Silver/Gold) with schema validation, three-tier fault escalation, pluggable `ExecutionBackend` strategy. Demonstrates engine-adapter integration via `PipelineCaseTransitionTest`. |
| `examples/spatial/` | `casehub-desiredstate-example-spatial` | `io.casehub.desiredstate.example.spatial` | Battlefield spatial/vector POC: `TerrainGrid`, `FogOfWar`, `BattlefieldWorld`, multiple goal compilers, `ZoneRebalanceFaultPolicy`, `GridRenderer`. Graph sufficiency research for spatial domains. |
| `examples/expansion/` | `casehub-desiredstate-example-expansion` | `io.casehub.desiredstate.example.expansion` | Build-then-defend lifecycle: primary test vehicle for `CompilationResult.Lifecycle` phase transitions. `ExpansionGoalCompiler` produces lifecycle with "construct" and "defend" phases. `ThreatResponseSituationRecompiler` escalates defense posture on situation. |
| `yaml/runtime/` | `casehub-desiredstate-yaml` | `io.casehub.desiredstate.yaml` | YAML surface: Jackson YAML deserializer (`YamlGraph`, `YamlNode`, `YamlDesiredState`), `NodeSpecRegistry` (Jandex-discovered `@NodeTypeId` → NodeSpec mapping), `VariableResolver` (Map → Preferences → Config), `YamlGraphRecorder` (`@Recorder` creating `GoalCompiler<Void>` from `GraphDescriptor` with `InlineNode`). |
| `yaml/deployment/` | `casehub-desiredstate-yaml-deployment` | `io.casehub.desiredstate.yaml.deployment` | Quarkus build extension: `YamlDesiredStateProcessor` scans `META-INF/desiredstate/*.yaml`, builds `@NodeTypeId` type registry from Jandex, validates (unknown types, dangling dependsOn, cycles), produces `DesiredStateGraphBuildItem` for cross-surface collision detection, registers `GoalCompiler<Void>` beans. |
| `plugin/api/` | `casehub-desiredstate-plugin-api` | `io.casehub.desiredstate.plugin.api` | `YamlNodeSpec` (NodeSpec adapter for YAML-declared types). Depends on `casehub-platform-yaml-step-core` — re-exports step pipeline SPI (`StepPrimitive`, `StepResult`, `StepContext`, `StepParameters`, `ExpressionEvaluator`) transitively. |
| `plugin/runtime/` | `casehub-desiredstate-plugin` | `io.casehub.desiredstate.plugin.runtime` | Plugin YAML model (`PluginModel`, `PluginParser`, `PluginHeader`, `PluginSpecSchema`, `PluginFieldDef`, `PluginProvisionerDef`, `PluginFaultPolicyDef`, `PluginCbrDef`, `PluginRasDef`), domain primitives as `@Plugin` records (`CompareStatePlugin`, `GraphqlCallPlugin`, `JsonExtractPlugin`, `ApprovalGatePlugin` — APT-registered), variable resolution (`SpecVariableSource`, `AuthVariableSource`, `PluginResolverFactory`), `YamlPluginProvisioner` (implements `NodeProvisioner`), `YamlPluginActualStateAdapter` (implements `ActualStateAdapter`), `ActualStateStepExecutor` (domain adapter: `Result` → `NodeStatus`), `PluginDescriptor`, `PluginValidator` (framework-neutral validation: spec schema, primitive existence with Levenshtein suggestions, interpolation refs, compare-state/approval-gate constraints), `PluginValidationException`, `CbrPluginMetadata`, `YamlPluginRasRegistrar`. |
| `plugin/deployment/` | `casehub-desiredstate-plugin-deployment` | `io.casehub.desiredstate.plugin.deployment` | Quarkus build extension: `YamlPluginProcessor` scans `META-INF/desiredstate/plugins/*.yaml`, delegates validation to `PluginValidator`, adds Jandex-based type conflict detection across `@NodeTypeId` registry. Produces `PluginBuildItem`. |
| `plugin/testing/` | `casehub-desiredstate-plugin-testing` | `io.casehub.desiredstate.plugin.testing` | YAML plugin test framework. `PluginTestExtension` (JUnit5 `@RegisterExtension` — lifecycle orchestrator), `PluginTestYamlParser` (Jackson YAML → `PluginTestSuite`), `PluginTestRunner` (exercises real `YamlPluginProvisioner`/`YamlPluginActualStateAdapter`), `PluginTestAssertions` (declarative assertion model), `FaultInjectingStepRunner` (step-level failure injection), `TestCredentialResolver`. Infrastructure: `HttpMockInfrastructure` (embedded WireMock with scenario support), `ShellSandboxInfrastructure` (temp directory). Test scope only. |
| `examples/pipeline-yaml/` | `casehub-desiredstate-example-pipeline-yaml` | `io.casehub.desiredstate.example.pipeline.yaml` | YAML-driven medallion pipeline. Side-by-side companion to `examples/pipeline-annotated/`. Reuses NodeSpec implementations from `examples/pipeline/` via `@NodeTypeId` annotations. |

---

## Internal Architecture

### ImmutableDesiredStateGraph

Default implementation of `DesiredStateGraph` SPI. Dual adjacency maps (forward: node -> deps, reverse: node -> dependents) using `Map.copyOf()`. Cycle detection via DFS on every edge addition. Dangling-dependency check on edge addition (both endpoints must exist). Version counter incremented on every mutation for CAS-based concurrent updates.

Created by `DefaultDesiredStateGraphFactory` (`@ApplicationScoped`).

### TransitionPlanner

Compares desired graph to actual state. Produces a `TransitionPlan` with topologically ordered additions (roots before leaves, Kahn's algorithm) and removals (orphaned nodes, leaves before roots). Plans are deterministic given the same inputs. Ordering rule: pruning before growing -- removals execute first, then additions.

**Flat-graph fast-path:** When the graph has no dependency edges and no ordering constraints, the planner skips the BFS topological sort and emits all additions in a single layer.

**Ordering constraints as virtual edges:** `OrderingConstraint(before, after)` entries on the graph are resolved during `topologicalSort()` as virtual in-degree increments. For each constraint, all nodes of type `after` receive virtual in-degree from all nodes of type `before`. A reverse map tracks virtual dependents for BFS propagation. Constraints that reference types with no matching nodes in the current plan are harmlessly ignored.

**Orphan spec resolution:** `plan(desired, actual, previousDesired)` resolves orphan node specs from the previous desired graph. When a node is removed from the desired graph but still present in actual state, the planner retrieves the node's original `DesiredNode` (with real spec, type, and humanGating) from `previousDesired`. Falls back to `UnknownSpec` (type "unknown") when no previous graph is available (cold start) or the orphan was never in any desired graph.

Exhaustive `NodeStatus` handling: `PRESENT` nodes are skipped (already correct), `ABSENT` nodes are additions, `DRIFTED` nodes are skipped by the planner (present but degraded -- fault policies handle them), `UNKNOWN` nodes are treated as additions (provision to resolve ambiguity).

### ReconciliationLoop

Per-tenant event-driven reconciliation engine (`@ApplicationScoped`). Two trigger paths:
- **Event-driven** -- subscribes to `MergedEventSource.stream()` with debouncing (default 1s window).
- **Periodic re-sync** -- interval-grouped timers from `NodeProvisionerRouter.resyncIntervalFor(NodeType)`. Types sharing the same effective interval share a timer.

Each cycle: read actual state -> detect drift (create `NODE_DEGRADED` fault events for `DRIFTED` nodes) -> evaluate drift faults -> load previous desired from `ReconciliationStateStore` -> plan transitions (with previous for orphan spec resolution) -> **plan approval gate** -> store current desired -> execute -> evaluate execution faults -> CAS update desired graph with mutations -> emit CloudEvents -> match CBR outcomes -> fire `GlobalReconciliationListener` callbacks. Store is cleaned up on tenant stop.

**Plan approval gate:** `PlanApprovalGate` injects between plan and execute with skip-and-recheck semantics. On each cycle: (1) check if a pending plan exists and its version still matches the current desired graph -- if stale, cancel and re-plan; (2) if no pending plan, evaluate the new plan via `PlanApprovalPolicy` -- `AutoApprove` proceeds, `RequireApproval` stores the plan and skips execution until the next cycle; (3) on re-check, `PlanApprovalHandler.check()` returns `Approved` (execute), `Pending` (skip again), or `Rejected` (emit `PLAN_REJECTED` fault). CloudEvents emitted: `PLAN_AWAITING_APPROVAL`, `PLAN_APPROVED`, `PLAN_REJECTED`, `PLAN_INVALIDATED`.

The loop never dies on exception -- a dead loop is worse than a failed cycle.

**Key methods:**
- `start(tenancyId, desired)` / `start(tenancyId, desired, listener)` -- fires immediate initial reconciliation
- `stop(tenancyId)` -- tears down tenant loop, fires `GlobalReconciliationListener.onTenantStopped`
- `updateDesired(tenancyId, newDesired)` -- atomic swap; recomputes interval groups if types changed
- `compareAndSetDesired(tenancyId, expected, newDesired)` -- CAS update for concurrent safety
- `getDesired(tenancyId)` -- read current desired graph
- `requestReconciliation(tenancyId)` -- out-of-band debounced trigger
- `setListener(tenancyId, listener)` -- set/replace per-tenant `ReconciliationListener`

**Builder pattern** (`ReconciliationLoop.Builder`) -- for test construction without CDI. Required params: planner, executor, actualStateAdapterRouter, faultPolicyEngine, mergedEventSource. Optional: router, debounceWindow, resyncInterval, cloudEventSink, cbrTracker, globalListeners.

### FaultPolicyEngine

Discovers all `FaultPolicy` beans via CDI `Instance<FaultPolicy>`. On fault event, runs all matching policies, merges mutations, detects conflicts (`ConflictingMutationException` when two policies produce contradictory mutations for the same node).

### NodeStepExecutor

Per-node execution logic extracted from `SimpleTransitionExecutor` — shared by both `SimpleTransitionExecutor` and `ParallelTransitionExecutor`. Encapsulates the cross-cutting concerns for a single node step:

1. OTel span creation per node
2. Human gating check (`node.requiresHuman(action)` → `HumanNodeHandler`)
3. Approval lifecycle (`PendingApprovalHandler.check()` → Pending/Rejected/Approved/None)
4. Lifecycle hooks (pre/post provision/deprovision)
5. Router delegation and result mapping to `StepOutcome`

`execute(DesiredNode, StepAction, DesiredStateGraph, String tenancyId) → StepOutcome` dispatches to the appropriate private method based on `StepAction` (PROVISION, DEPROVISION, SUSPEND, RESUME).

Produced via `@Produces @DefaultBean` in `RuntimeBeans`.

### SimpleTransitionExecutor

`@DefaultBean` -- sequential executor. Delegates per-node execution to `NodeStepExecutor`. Walks removals (leaves-first) then additions (roots-first) using `flatRemovals()`/`flatAdditions()` accessors on `TransitionPlan`.

### ParallelTransitionExecutor

Layer-based concurrent provisioning via virtual threads (`Executors.newVirtualThreadPerTaskExecutor()`). Each topological layer executes in parallel; layers execute sequentially. Per-NodeType `Semaphore` rate limiting from `NodeProvisionerRouter.maxConcurrencyFor()`. Failure propagation: when a node fails, all dependents in subsequent layers are marked `Failed("dependency ... failed")`. OTel context propagation to virtual threads. Configurable layer timeout with `shutdownNow()` interrupt.

Activated via `PARALLEL_EXECUTION` `BooleanPreference` in `DesiredStatePreferenceKeys`. Conditional production in `RuntimeBeans` and `DesiredStateRuntimeAutoConfiguration`.

### StatefulNodeProvisioner

Decorator wrapping any `NodeProvisioner` with per-node `OrcStateMachine<NodeLifecycleState>` (from yaml-core). Validates lifecycle transitions via CAS-based state machines — invalid transitions return `Failed` without calling the delegate. Fires `TransitionAction` items from `NodeLifecycleDefinition.onEnter`/`onExit` with try-catch-log guards (action failure never blocks the provision).

State machines are keyed by `(tenancyId, NodeId)` in a `ConcurrentHashMap`. Initial state is inferred from the action type (PROVISION → ABSENT, DEPROVISION → PRESENT, etc.) or set explicitly via `initializeNodeState()` for state reconstruction from actual state after restarts.

The wrapping is transparent — `StatefulNodeProvisioner` forwards `handledTypes()`, `resyncInterval()`, `maxConcurrency()` to the delegate and overrides `supportsStatefulLifecycle()` based on `NodeLifecycleDefinition.supportsSuspendResume()`.

**CDI wiring:** `StatefulNodeProvisionerRouter` (`@ApplicationScoped`) wraps provisioners with matching `NodeLifecycleDefinition` beans. `CdiNodeProvisionerRouter` becomes `@DefaultBean` fallback. `CdiTransitionActionHandler` dispatches `TransitionAction.EmitEvent` to `ReconciliationEventEmitter.lifecycleStateEntered()` + `Event<CloudEvent>`.

**Spring wiring:** `DesiredStateRuntimeAutoConfiguration.nodeProvisionerRouter()` performs the same wrapping inline using `DefaultNodeProvisionerRouter`.

### OpenTelemetry Tracing

Comprehensive span tree per cycle using `GlobalOpenTelemetry.getTracer("io.casehub.desiredstate")`:
- `reconcile` -- full-graph or type-filtered with `desiredstate.reconcile.types`
- `readActual` -- with `desiredstate.node.count`
- `detectDrift` -- with `desiredstate.drift.count` (conditional -- only when drift found)
- `plan` -- with `desiredstate.additions`, `desiredstate.removals`
- `execute`
- `faultFeedback` -- with `desiredstate.fault.count`, `desiredstate.mutation.count` (conditional -- only when faults exist)

Library instrumentation pattern: tracer obtained via `GlobalOpenTelemetry`, not CDI injection. Without an OTel SDK on classpath, tracing is no-op -- zero overhead. Errors set `StatusCode.ERROR` and call `recordException()`.

### Multi-Provisioner Dispatch

`NodeProvisionerRouter` (API interface) / `DefaultNodeProvisionerRouter` (runtime impl): each `NodeProvisioner` declares `handledTypes()` and `resyncInterval()`. The router builds a `Map<NodeType, NodeProvisioner>` lookup table, enforcing no `NodeType` is claimed by two provisioners (fail-fast `IllegalArgumentException` at construction). Missing provisioner for a node type returns `Failed("No provisioner for node type: X")`. Validates resync intervals >= 1 second.

`CdiNodeProvisionerRouter` -- CDI subclass injecting `Instance<NodeProvisioner>` and `PreferenceProvider` for interval overrides.

### Multi-Adapter Dispatch

`ActualStateAdapterRouter` (API interface) / `DefaultActualStateAdapterRouter` (runtime impl): routes `readActual()` by `NodeType` using adapter `handledTypes()` declarations. Always calls all adapters (orphan detection for deprovision). Merges results.

`CdiActualStateAdapterRouter` -- CDI subclass injecting `Instance<ActualStateAdapter>`.

### Multi-Source Event Composition

`MergedEventSource` (API interface) / `DefaultMergedEventSource` (runtime impl): composes multiple domain `EventSource` streams via `Multi.merge()` with per-stream error isolation (retry + recover). Single-source optimisation bypasses retry wrapping.

`CdiMergedEventSource` -- CDI subclass injecting `Instance<EventSource>`.

### Per-Type Reconciliation Scheduling

Types are grouped by their effective resync interval (provisioner default or Preferences override). Each distinct interval gets one `ScheduledFuture` reconciling all types at that frequency. `reconcileTypes(Set<NodeType>)` filters the desired graph via `filterByTypes()` and reconciles only matching types. Different node types can have different reconciliation frequencies. Scheduler pool size scales with the number of distinct interval groups (capped at available processors).

### LifecycleManager

`@ApplicationScoped` -- orchestrates multi-phase `CompilationResult.Lifecycle` deployments. Internal `TenantLifecycle` record tracks `(List<Phase>, phaseIndex)`. On `onCycleCompleted()`: checks if current phase's `completionCondition.isComplete()` against actual state, computes next phase index, and advances via **dual CAS**: `lifecycles.replace(tenancyId, current, next)` on the `ConcurrentHashMap` entry + `loop.compareAndSetDesired(tenancyId, desired, nextPhase.graph())` on the `AtomicReference`. If either CAS fails (concurrent update), rolls back. `casRetryMutations()` also uses a CAS retry loop for fault-policy mutations.

**Key methods:** `start(tenancyId, CompilationResult)`, `stop(tenancyId)`, `updateDesired(tenancyId, CompilationResult)`.

### SituationRecompiler Chain

`SituationRecompilerEngine` (`@ApplicationScoped`) -- chain-of-responsibility aggregation of `SituationRecompiler` beans ordered by `priority()` (ascending). The ras-adapter module provides ganglia as situation detectors; `CbrSituationRecompiler` provides CBR-based recompilation at `priority() = Integer.MAX_VALUE` (fallback position). Domain-specific recompilers run first.

### FaultCountEvictionListener

`@ApplicationScoped` `GlobalReconciliationListener` -- after each reconciliation cycle, calls `FaultCountStore.evictAcrossNamespaces(tenancyId, retainedNodes)` where `retainedNodes` are the current graph's node IDs. This removes stale fault counts for nodes that have been removed from the graph. Also calls eviction on `onTenantStopped`. No namespace registry needed -- `evictAcrossNamespaces` works across all namespaces.

### CrossDomainCompositionEngine

`io.casehub.desiredstate.runtime.composition` -- push-model multi-domain composition. Sits above `LifecycleManager` in the call stack.

**Registration:** Domains register `DomainRegistration` (CompilationResult + provides/requires/readinessCondition/situationRecompilers) via `registerDomain()` during CDI startup. Registration order enforced via `@Priority` -- domain observers fire at default priority, the engine's observer fires at `PLATFORM_AFTER + 1000`.

**Validation (compose()):** Duplicate provides detection, unsatisfied requires detection, circular dependency detection (Kahn's algorithm), node ID uniqueness across domains (differing specs fail-fast, identical specs allowed).

**Flattened mode:** Overlays all domain graphs in topological order. Cross-domain edges connect requiring domain's root nodes to providing domain's typed nodes. The composed graph is a single `DesiredStateGraph` passed to `LifecycleManager` as `CompilationResult.single()`.

**Per-domain lifecycle:** Each domain's `CompilationResult` may be `Lifecycle`. The engine tracks per-tenant per-domain phase state via `TenantCompositionState` (immutable record). `GlobalReconciliationListener.onReconciliationCycleCompleted()` evaluates per-domain `CompletionCondition` and advances phases. Recomposition serialized via `synchronized(recomposeLock)`.

**SituationRecompiler integration:** Domain-specific recompilers receive their domain graph (not the composed graph). The engine maintains a priority-sorted recompiler list with domain reverse index. `handleReplan()` replaces the affected domain's graph and recomposes. `DesiredStateReplanDispatch` delegates to the engine when composition is active.

**Hierarchical mode:** `buildMetaGraph()` creates a DesiredStateGraph with one node per domain (NodeType "domain", `DomainNodeSpec` spec). `DomainNodeProvisioner` handles domain-level nodes -- checks readiness via `CompletionCondition`. `DomainActualStateAdapter` reports domain-level node status.

**Thread safety:** `recomposeLock` serializes all paths that read-all-domains-then-recompose (phase advancement + replan). `TenantCompositionState` and `DomainPhaseState` are immutable records.

### ReconciliationEventEmitter

Package-private class instantiated by `ReconciliationLoop`. Builds CloudEvents for reconciliation lifecycle: `ReconciliationCompletedData` (cycle summary with per-node outcome map), `NodeFaultedData` (per-node failures), `NodeDriftedData` (per-node drift), `NodeRecoveredData` (per-node recovery from DRIFTED to PRESENT). CloudEvent type URIs defined in `DesiredStateEventTypes`.

### NoOp Default Beans

All `@DefaultBean` -- provide safe defaults when no domain-specific implementation is present. Displacement by `@ApplicationScoped` classpath presence:

| Default | Module | Behaviour | Displaced by |
|---------|--------|-----------|-------------|
| `NoOpHumanNodeHandler` | runtime | Skips node (Skipped outcome) | Engine-adapter `HumanTaskTarget` bindings |
| `NoOpPendingApprovalHandler` | runtime | Returns Failed on recordPending (misconfiguration signal) | `WorkItemPendingApprovalHandler` (work-adapter) |
| `NoOpConfigurationRetriever` | runtime | Returns empty list | Domain-specific retriever |
| `NoOpConfigurationAdapter` | runtime | Returns empty Optional | Domain-specific adapter |
| `DefaultFaultCountStore` | runtime | Wraps `InMemoryFaultCountStore` | `JpaFaultCountStore` (persistence-jpa) or custom store |
| `DefaultReconciliationStateStore` | runtime | Wraps `InMemoryReconciliationStateStore` | `JpaReconciliationStateStore` (persistence-jpa) or custom store |

---

## Engine Adapter Architecture

When `casehub-desiredstate-engine` is on the classpath, `CaseTransitionExecutor` displaces `SimpleTransitionExecutor`. Transition plans become casehub-engine cases:

1. **Pre-filtering** -- CTE checks `PendingApprovalHandler` for each step. `Pending` steps are skipped, `Rejected` steps fire rejection. Only `None`/`Approved` steps proceed to case creation.
2. **Prune phase** -- automated removals become a Serverless Workflow where each step calls `desiredstate:dispatch` with `action=DEPROVISION`. Executed as a `FlowWorkerFunction` in a `Worker`.
3. **Grow phase** -- automated additions become a separate workflow with `action=PROVISION`.
4. **Human tasks** -- additions/removals with human gating become `HumanTaskTarget` bindings in the case definition (binding names: `human-provision-<nodeId>`, `human-deprovision-<nodeId>`).
5. **Case lifecycle** -- CTE cancels any previous active case before starting a new one (via `DesiredStateExecutionRegistry.getActiveCaseId`), cascading cancellation to associated WorkItems.

### Key Classes

| Class | Responsibility |
|-------|---------------|
| `CaseTransitionExecutor` | `@ApplicationScoped` `TransitionExecutor`. Generates two-phase case (prune Worker, grow Worker), partitions human nodes into `HumanTaskTarget` bindings. Reports outcomes optimistically (V1). |
| `TransitionWorkflowGenerator` | `@ApplicationScoped`. Generates Serverless Workflow 1.0 definitions from `List<OrderedStep>`. Each step becomes a sequential `call` task invoking `desiredstate:dispatch`. |
| `DesiredStateDispatch` | `@ApplicationScoped`. Registers `desiredstate:dispatch` via `CallableDispatchRegistry`. Handles full PendingApproval lifecycle within workflow steps: check -> provision/deprovision -> record pending. Routes via `NodeProvisionerRouter`. |
| `DesiredStateReplanDispatch` | `@ApplicationScoped`. Registers `desiredstate:replan` for RAS-triggered situation response. Reads current desired graph via `ReconciliationLoop.getDesired()`, reads actual state via `ActualStateAdapterRouter`, calls `SituationRecompilerEngine.recompile()`, and if a new result is returned, calls `LifecycleManager.updateDesired()`. |
| `DesiredStateExecutionRegistry` | `@ApplicationScoped`. Tracks per-execution `DesiredStateExecutionContext` (graph + tenancyId) and active case IDs per tenant. |
| `DesiredStateExecutionContext` | Record: `(DesiredStateGraph graph, String tenancyId)`. |

V1 reports outcomes optimistically -- proper case completion observation is a follow-up.

---

## Bridge Adapter Architecture

Bridge adapters connect the desired-state runtime to external infrastructure platforms without requiring Java `NodeProvisioner` implementations. A YAML manifest declares resource types and their lifecycle operations; the bridge runtime wires everything into the reconciliation loop automatically.

### Discovery Pipeline

1. **Manifest scan** -- At build time (Quarkus deployment extension) or startup (Spring auto-config), bridge manifests are discovered at `META-INF/desiredstate/bridges/*.yaml`
2. **Parsing** -- `BridgeManifestParser` deserializes YAML into `BridgeDescriptor` (protocol, credential ref, type descriptors with lifecycle config)
3. **Bean registration** -- `BridgeDiscovery` converts descriptors into `BeanRegistration` entries: one `NodeProvisioner` (via `BridgeProvisioner`) and one `ActualStateAdapter` (via `BridgeActualStateAdapter`) per bridge
4. **Framework wiring** -- Quarkus: `BridgeRecorder` registers synthetic beans at `RUNTIME_INIT`. Spring: `SmartInitializingSingleton` registers beans after context refresh

### BridgeProvisioner Adapter

`BridgeProvisioner` implements `NodeProvisioner` and delegates to the underlying `BridgeProvider`. It transparently handles capability mixins:

- **PlanCapable** -- if the provider implements `PlanCapable`, `BridgeProvisioner` calls `plan()` before `provision()` to preview changes
- **ImportCapable** -- when `BridgeNodeSpec.importId()` is set and no state exists in `BridgeOutputStateStore`, `BridgeProvisioner` calls `importResource()` instead of provision, seeding the state store from cloud reality
- **SuspendCapable** -- routes `suspend()`/`resume()` calls to the provider when supported

### Implementing a New BridgeProvider

To add support for a new infrastructure platform:

1. **Create the provider** -- implement `BridgeProvider` with `provision`, `deprovision`, `readState`. Optionally implement `PlanCapable`, `ImportCapable`, `SuspendCapable`
2. **Error classification** -- implement an error classifier that maps platform-specific errors to `BridgeErrorCategory` (`TRANSIENT`, `PERMANENT`, `AUTH`). TRANSIENT errors are retried; PERMANENT errors are not; AUTH errors trigger credential refresh
3. **Manifest extension** (optional) -- if the platform needs per-type configuration beyond the standard `BridgeTypeDescriptor`, create an extension parser (see `AnsibleManifestExtensionParser` for the pattern)
4. **Write a bridge manifest** -- place a YAML file at `META-INF/desiredstate/bridges/` declaring the protocol and types

### Existing Adapters

| Adapter | Protocol | Communication | Capabilities | Key Differentiator |
|---------|----------|--------------|--------------|-------------------|
| Ansible | CLI | `ansible-playbook` subprocess with JSON callback | `PlanCapable`, `ImportCapable`, `SuspendCapable` | Per-type module routing via manifest `ansible:` extension blocks. Playbook + inventory generated per operation. Suspend/resume via configurable module + state param per type |
| Terraform | gRPC | go-plugin protocol (v5/v6) direct to provider binary | `PlanCapable`, `ImportCapable`, `SuspendCapable` | Zero-config schema discovery. Per-tenant process isolation with config-hash routing. Auto-mTLS. Suspend/resume via attribute toggle (e.g. `instance_state`) |
| Mock Cloud | In-memory | Direct method calls | `PlanCapable`, `ImportCapable`, `SuspendCapable` | Teaching example (`examples/bridge-cloud/`). Mixed graph: bridge-managed infrastructure + Java-provisioned app deployments. VM type supports suspend (status toggle); storage does not |

### Testing with bridge/testing TCK

The `bridge/testing` module provides a test framework for validating `BridgeProvider` implementations:

- **Mock providers** -- `MockBridgeProvider`, `MockPlanCapableBridgeProvider`, `MockSuspendCapableBridgeProvider`, `MockImportCapableBridgeProvider` with fault injection for simulating failures
- **Contract tests** -- `BridgeProviderContractTest` validates the core lifecycle contract. `PlanCapableContractTest`, `SuspendCapableContractTest`, `ImportCapableContractTest` validate each capability mixin independently
- **BridgeTestExtension** -- JUnit5 extension that wires up the mock infrastructure. Use with `@RegisterExtension`

```java
@RegisterExtension
static BridgeTestExtension bridge = BridgeTestExtension.builder()
    .provider(new MyCustomBridgeProvider())
    .build();

@Test
void provisionCreatesResource() {
    BridgeResult result = bridge.provision("my-node", Map.of("key", "value"));
    assertThat(result.status()).isEqualTo(BridgeResult.Status.SUCCESS);
}
```

---

## CBR Internals

### CbrFaultPolicy

`@ApplicationScoped` `FaultPolicy` -- CBR retrieve -> filter by confidence -> adapt -> `GraphDiff` to diff adapted graph fragment against current graph (scoped by NodeType) to produce `List<GraphMutation>`. Records proposal via `CbrProposalTracker`.

### CbrSituationRecompiler

`@ApplicationScoped` `SituationRecompiler` -- same retrieve/adapt pipeline for situation events. Returns `Optional<CompilationResult>` (whole-graph replacement). Priority `Integer.MAX_VALUE` (fallback in chain).

### CbrProposalTracker

`@ApplicationScoped` -- mediates CBR proposals and reconciliation outcomes. `recordProposal()` stores proposals keyed by affected nodeIds. `matchOutcomes(TransitionResult)` maps affected nodeIds to outcomes (SUCCEEDED, FAILED, SKIPPED, REJECTED, SUPERSEDED, ALREADY_PRESENT), computes success rate, and returns `CbrOutcomeData` records.

### GraphDiff

Package-private utility. Diffs an adapted graph fragment against the current graph to produce `List<GraphMutation>`. `targetNodeId(GraphMutation)` extracts the target NodeId from any mutation variant. Scopes comparison by NodeType.

### CloudEvent Feedback

Outcomes are emitted as `io.casehub.cbr.outcome` CloudEvents with extensions for tenancyId, cbrPath, and successRate -- closing the CBR feedback loop. Type URIs defined in `CbrEventTypes`.

---

## Dependencies

### Depends On

| Repo | Module | How |
|------|--------|-----|
| `casehub-platform` | `platform-api` | Via parent BOM. Tenancy, governance types, preference types (`DurationPreference`, `DoublePreference`, `IntPreference`). |
| `casehub-engine` | `engine-api`, `engine-common`, `engine-flow` | Engine-adapter only: `CaseHubRuntime`, `CaseDefinition`, `FlowWorkerFunction`, `CallableDispatchRegistry`. |
| `casehub-worker` | `worker-api` | Engine-adapter only: `Worker`, `Capability`. |
| `casehub-work` | `work-api` | Work-adapter only: `WorkItemCreator`, `WorkItemCreateRequest`, `WorkItemRef`. |
| `casehub-ras` | `ras-api` | RAS-adapter only: `Ganglion`, `JavaSwitchGanglion`, `SituationDefinitionProvider`, `CorrelationKeyExtractor`, `ActiveSituation`. Also `ras-api` in the API module for `SituationRecompiler` signature. |

### Depended On By

| Repo | What it uses |
|------|-------------|
| `casehub-ops` | `desiredstate-api` -- deployment desired-state domain (ops module uses the graph SPIs) |

---

## Examples Summary

Four examples validate the SPI surface:

| Example | Domain pattern | Key SPI exercise |
|---------|---------------|-----------------|
| **Dungeon** | Flat dependency graph (rooms -> creatures) | Basic GoalCompiler, NodeProvisioner, FaultPolicy, HumanNodeHandler, 2D tile visualizer (SSE) |
| **Pipeline** | Medallion layers (Bronze/Silver/Gold) | Inferred dependencies, three-tier fault escalation (retry -> AI -> human), `ExecutionBackend` strategy, PendingApproval gates, schema validation |
| **Spatial** | 10x10 terrain grid | Multiple goal compilers, FaultPolicy with ActualState, situation detection integration, graph model stress test |
| **Expansion** | Build-then-defend lifecycle | `CompilationResult.Lifecycle` with construct/defend phases, `CompletionCondition`, `SituationRecompiler` for threat-triggered replanning, HTN planning strategies |

---

## Current State

- Core framework complete: API, runtime, testing, engine-adapter, work-adapter, ras-adapter, persistence-jpa all on main.
- Four working examples (dungeon, pipeline, spatial, expansion) demonstrating the full SPI surface including lifecycle phases and spatial graph sufficiency.
- Engine-adapter integration demonstrated in `PipelineCaseTransitionTest`.
- CBR pipeline complete: retrieve, adapt, apply, outcome feedback via CloudEvents.
- Multi-provisioner dispatch with per-type reconciliation scheduling. `NodeStepExecutor` extraction for shared per-node execution logic. `ParallelTransitionExecutor` for layer-based concurrent provisioning via virtual threads. `StatefulNodeProvisioner` decorator for OrcStateMachine lifecycle enforcement.
- `LifecycleManager` for multi-phase deployments with dual CAS phase transitions.
- `SituationRecompiler` SPI with CBR and RAS-adapter implementations.
- Comprehensive OTel tracing on all reconciliation phases.
- JPA-backed `FaultCountStore` in persistence-jpa module with Flyway migration.
- `FaultCountEvictionListener` for automatic stale fault count cleanup.
- `ReconciliationLoop.Builder` for test construction without CDI. `shutdown()` is public for inner loop cleanup.
- Cross-domain composition engine (#140): push-model registration, flattened/hierarchical modes, per-domain lifecycle tracking, SituationRecompiler integration with domain graph scoping.
- `TransitionExecutor` returns `TransitionResult` directly (blocking; Mutiny `Uni` wrapper removed in #91).
- `ReactiveNodeProvisioner` deleted (#53) -- zero implementations, dead SPI.
- `WorkItemHumanNodeHandler` removed (#72) -- creating orphaned WorkItems without case lifecycle is not valid.
- No graph persistence module -- graphs are in-memory only.
- `CaseTransitionExecutor` reports outcomes optimistically (V1); proper case completion observation is a follow-up.

---

## Core Extraction Pattern

Framework-neutral logic is extracted into `-core` modules so the runtime can be embedded in both Quarkus and Spring Boot applications. This follows the platform-wide pattern from `casehubio/parent#469`.

### Module Layering

| Layer | Module | Contains |
|-------|--------|----------|
| Core POJOs | `runtime-core/` | TransitionPlanner, ReconciliationLoop, FaultPolicyEngine, NodeStepExecutor, SimpleTransitionExecutor, ParallelTransitionExecutor, StatefulNodeProvisioner, TransitionActionHandler, CBR chain, composition engine. Constructor injection, `List<T>` for multi-bean, `Consumer<T>` for events. Zero CDI, zero Spring. |
| Quarkus wiring | `runtime/` | CDI bridges (`CdiNodeProvisionerRouter`, `CdiActualStateAdapterRouter`, `CdiMergedEventSource`) + `RuntimeBeans` (`@Produces` methods instantiating core POJOs) + lifecycle classes. |
| Spring wiring | `runtime-spring/` | `@AutoConfiguration` with `@Bean` methods instantiating core POJOs. `Instance<T>` → `List<T>`, `Event<CloudEvent>` → `ApplicationEventPublisher`. |
| Shared entities | `persistence-jpa-common/` | `FaultCountEntity`, `ReconciliationStateEntity`, `GraphSerializer`. Used by both Quarkus and Spring JPA modules. |

### Factory Pattern for Graph Declaration Surfaces

Each graph declaration surface (annotations, YAML, TypeScript DSL) has factory classes that create `GoalCompiler` instances from descriptors:

| Factory | Location | Creates from |
|---------|----------|-------------|
| `GoalCompilerFactory` | `annotations/runtime` | `GraphDescriptor` → `GoalCompiler<?>` |
| `FaultPolicyFactory` | `annotations/runtime` | `FaultPolicyDescriptor` → `ThresholdFaultPolicy` |
| `YamlGoalCompilerFactory` | `yaml/runtime` | `YamlGraph` + `NodeSpecRegistry` → `GoalCompiler<?>` |
| `TsGoalCompilerFactory` | `ts-dsl/runtime` | `TsEnvelope` + `NodeSpecRegistry` → `GoalCompiler<?>` |

Factories live alongside their descriptor types in the runtime module (not in a separate `-core` module) to avoid cyclic dependencies. Both the Quarkus `@Recorder` and the Spring `@AutoConfiguration` call the same factory.

`DescriptorScanner` in `annotations/core` provides shared Jandex-based scanning logic — builds `GraphDescriptor` and `FaultPolicyDescriptor` from a Jandex `IndexView`. Used by both the Quarkus deployment module and `annotations-spring`.

### Dependency Direction

```
api (zero-dep)
 └── runtime-core (api only)
      ├── runtime (runtime-core + quarkus-arc)
      └── runtime-spring (runtime-core + spring-boot-autoconfigure)
```

The `-core` module never depends on Quarkus or Spring. The framework-specific modules depend on `-core` and add their wiring.

### Adding a New Bean to runtime-core

1. Write the POJO in `runtime-core/` with a public constructor accepting plain types (`List<T>` not `Instance<T>`, `Consumer<T>` not `Event<T>`).
2. Add a `@Produces` method in `RuntimeBeans.java` (runtime module) that bridges CDI types to the core constructor.
3. Add a `@Bean` method in `DesiredStateRuntimeAutoConfiguration` (runtime-spring module) that bridges Spring types.
4. No CDI or Spring imports in the POJO itself.
