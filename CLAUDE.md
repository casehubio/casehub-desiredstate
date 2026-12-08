# CaseHub Desired State

## Project Type

type: java

## Repository Role

Foundation-tier generic desired-state management runtime. Domain-agnostic — knows about graphs, nodes,
edges, planners, reconciliation loops, and fault policy primitives. Knows nothing about Kubernetes pods,
IoT devices, CaseHub agents, or infrastructure resources. Domains plug in via SPIs.

**Tier:** Foundation (alongside casehub-platform, casehub-ledger, casehub-work, casehub-qhorus in the build order)

**Design philosophy:** Generic first, domains layered on top. The runtime is written once. Each new domain
contributes only domain-specific knowledge via SPIs: GoalCompiler, ActualStateAdapter, NodeProvisioner,
FaultPolicy, DriftPolicy, EventSource, HumanNodeHandler, PendingApprovalHandler. NodeProvisionerRouter dispatches to
provisioners by NodeType. Execution delegates to TransitionExecutor SPI — SimpleTransitionExecutor (default)
for lightweight deployments; CaseTransitionExecutor (casehub-engine-desiredstate, classpath-activated) for case-backed
execution with Worker(Workflow) phases via casehub-engine-flow.

**Architecture:** `ARC42STORIES.MD` — Arc42Stories format, CaseHub Foundation-tier profile
**Research doc:** `docs/research/2026-06-07-desired-state-management-research.md`
**Design spec:** `docs/specs/2026-06-12-generic-runtime-design.md`

## Platform Docs
- [Platform Index](https://raw.githubusercontent.com/casehubio/parent/main/docs/INDEX.md) — discovery index (start here)
- [Building Platform](https://raw.githubusercontent.com/casehubio/parent/main/docs/guides/building-platform.md) — platform contributor guide

## Repo Guide

This repo owns its own documentation, synced to parent via CI:
- `docs/guides/consumer-guide.md` — for app builders: modules, APIs, quick start
- `docs/guides/contributor-guide.md` — for platform builders: architecture, SPIs, internals

Update the relevant guide in the same session when implementation changes modules, SPIs, or public APIs. Do not defer — drift compounds.

Read `docs/guides/consumer-guide.md` for app-level work. Only read `docs/guides/contributor-guide.md` when modifying this repo's internals or extension points.

## Build Commands

```bash
mvn --batch-mode install
mvn --batch-mode deploy -DskipTests   # CI only — requires GITHUB_TOKEN
```

## Module Structure

| Module | Artifact | Root package | Purpose |
|--------|----------|-------------|---------|
| `api/` | `casehub-desiredstate-api` | `io.casehub.desiredstate.api` | Core SPIs + domain types. Pure Java, Mutiny provided, CDI annotations provided. `@NodeTypeId` — type annotation for YAML-addressable NodeSpec classes (maps type string for registry discovery). `DomainId` — value type for cross-domain composition identity. Drift policy types: `DriftPolicy`, `DriftDecision`, `DriftContext`, `ExemptionSpec`, `RevertMode`, `RevertCondition`, `Exemption`, `ExemptionStore`, `InMemoryExemptionStore`, `NodeDriftExemptedData`. Ordering: `OrderingConstraint(NodeType before, NodeType after)`. Plan approval: `PlanApprovalPolicy`, `PlanApprovalHandler`, `PlanApprovalDecision`, `GateDecision`, `PendingPlan`, `PlanAwaitingApprovalData`, `PlanApprovedData`, `PlanRejectedData`, `PlanInvalidatedData`. Discovery: `DiscoveryAdapter` (SPI — graph-less resource enumeration by type), `DiscoveredNode` (resourceId, type, state, spec), `MapNodeSpec` (generic NodeSpec backed by `Map<String, Object>`). |
| `runtime-core/` | `casehub-desiredstate-runtime-core` | `io.casehub.desiredstate.runtime` | Framework-neutral POJOs — TransitionPlanner, ReconciliationLoop, FaultPolicyEngine, ImmutableDesiredStateGraph, SimpleTransitionExecutor, NodeStepExecutor, ParallelTransitionExecutor, StatefulNodeProvisioner, TransitionActionHandler, DefaultNodeProvisionerRouter, DefaultFaultCountStore, DefaultReconciliationStateStore, FaultCountEvictionListener, DriftPolicyEngine, DefaultExemptionStore, ExemptionEvictionListener, DesiredStatePreferenceKeys, SituationRecompilerEngine, CbrFaultPolicy, CbrSituationRecompiler, CbrProposalTracker, GraphDiff, ReconciliationEventEmitter, DefaultActualStateAdapterRouter, DefaultMergedEventSource, DefaultDesiredStateGraphFactory, PlanApprovalGate, LifecycleManager, DefaultLifecycleStepExecutor, LoggingNotificationSink, DefaultDiscoveryAdapterRouter, DiscoveryOrchestrator, DiscoveryRequest, DiscoveryResult. NoOp fallbacks: NoOpHumanNodeHandler, NoOpPendingApprovalHandler, NoOpConfigurationRetriever, NoOpConfigurationAdapter, NoOpPlanApprovalPolicy, NoOpPlanApprovalHandler, NoOpSituationSource. Constructor injection, no CDI, no Spring. **Composition subpackage** (`runtime.composition`): CrossDomainCompositionEngine, DomainRegistration, DomainPhaseState, TenantCompositionState, DomainNodeSpec, DomainNodeProvisioner, DomainActualStateAdapter — push-model multi-domain composition with flattened/hierarchical modes. **Cascade recompilation**: `CascadeRecompiler` (SPI — opt-in callback for downstream domain adaptation when upstream provides change), `CascadeContext` (addedTypes, removedTypes, upstreamChanges, currentDomainGraph, actual, tenancyId), `ProvidesChange` (domainId, added, removed). CloudEvent data: `CascadeTriggeredData`, `CascadeCompletedData`, `CascadeDomainRecompiledData`. |
| `runtime/` | `casehub-desiredstate` | `io.casehub.desiredstate.runtime` | Quarkus CDI wiring — depends on runtime-core. CDI bridges (CdiNodeProvisionerRouter (`@DefaultBean`), StatefulNodeProvisionerRouter (lifecycle-aware, wraps provisioners with `StatefulNodeProvisioner`), CdiTransitionActionHandler (CloudEvent dispatch for lifecycle actions), CdiActualStateAdapterRouter, CdiDiscoveryAdapterRouter, CdiMergedEventSource: `Instance<T>` → `List<T>`), RuntimeBeans (`@Produces` methods instantiating runtime-core POJOs and `@DefaultBean` fallbacks), SituationRecompilerDispatch (`@Observes` lifecycle — CDI-only, no Spring equivalent). |
| `runtime-spring/` | `casehub-desiredstate-runtime-spring` | `io.casehub.desiredstate.runtime.spring` | Spring `@AutoConfiguration` — `@Bean` methods instantiating runtime-core POJOs. CDI bridges: `Event<CloudEvent>` → `ApplicationEventPublisher`, `Instance<T>` → `List<T>`, `@DefaultBean` → `@ConditionalOnMissingBean`. Full fallback bean parity with CDI: HumanNodeHandler, PendingApprovalHandler, LifecycleStepExecutor, NotificationSink, ConfigurationRetriever, ConfigurationAdapter, MergedEventSource, ActualStateAdapterRouter, PlanApprovalPolicy, PlanApprovalHandler. LifecycleManager bean. NodeProvisionerRouter with PreferenceProvider + StatefulNodeProvisioner wrapping. `SpringJandexSupport` — shared Jandex index loading and `@NodeTypeId` scanning utility for all Spring surface modules. |
| `testing/` | `casehub-desiredstate-testing` | `io.casehub.desiredstate.testing` | Mock SPIs and test fixtures. `MockDriftPolicy`, `MockExemptionStore`. **Test scope only.** |
| `work-adapter/` | `casehub-desiredstate-work` | `io.casehub.desiredstate.work` | WorkItemPendingApprovalHandler — WorkItem-backed approval lifecycle via WorkItemCreator SPI. Classpath-activated, displaces NoOpPendingApprovalHandler. |
| `examples/dungeon/` | `casehub-desiredstate-example-dungeon` | `io.casehub.desiredstate.example.dungeon` | Nefarious Dungeons — teaching example implementing all SPIs with 2D tile visualizer. |
| `examples/pipeline/` | `casehub-desiredstate-example-pipeline` | `io.casehub.desiredstate.example.pipeline` | Data Pipeline — teaching example with medallion architecture (Bronze/Silver/Gold), schema validation, three-tier fault escalation (retry → AI → human), pluggable `ExecutionBackend` strategy per processing stage. PendingApproval gates on Gold-tier nodes. |
| `examples/spatial/` | `casehub-desiredstate-example-spatial` | `io.casehub.desiredstate.example.spatial` | Spatial/vector POC — 10x10 terrain grid, fog of war, three scenarios evaluating graph model with spatial state. Defense posture, attack waypoints, force distribution. |
| `examples/expansion/` | `casehub-desiredstate-example-expansion` | `io.casehub.desiredstate.example.expansion` | Expansion — build-then-defend lifecycle teaching example with HTN planner, fault-triggered replanning via SituationRecompiler. |
| `annotations/runtime/` | `casehub-desiredstate-annotations` | `io.casehub.desiredstate.annotations` | Annotation-driven graph declarations: `@DesiredState`, `@Node`, `@DeclareNode`, `@DependsOn`, `@FaultPolicyDef`, `@Tier`, `@Customize`, `@DesiredStateQualifier`, `@OrderBefore`. Graph rewriting: `@GraphRule`, `@Match`, `@DirectDep`, `@Reaches`, `@NotExists`, `Direction` enum. Graph validation: `@GraphInvariant`. Two models: interface (`@DesiredState` + `@Node`) and class-based (`@DeclareNode`). **Graph abstraction layer** (`graph` subpackage): `GraphView<N>`, `MutableGraphView<N>`, `GraphReader<G,N>`, `GraphWriter<G,N>`, `GraphCycleException`. **Generic engines**: `GraphRuleEngine`, `GraphInvariantEngine`, `PatternMatchingSupport`, `PatternEvaluator`, `GraphPatternMatcher`. Descriptor records (`NodeDescriptor`, `GraphRuleDescriptor`, `GraphInvariantDescriptor`, `PatternParameterDescriptor`, `OrderingConstraintDescriptor`). **Framework-neutral factories**: `GoalCompilerFactory` (`GraphDescriptor → GoalCompiler`), `FaultPolicyFactory` (`FaultPolicyDescriptor → ThresholdFaultPolicy`). Quarkus `@Recorder` (`DesiredStateGraphRecorder`) delegates to factories. |
| `annotations/core/` | `casehub-desiredstate-annotations-core` | `io.casehub.desiredstate.annotations.core` | Framework-neutral Jandex scanner — `DescriptorScanner` builds `GraphDescriptor` and `FaultPolicyDescriptor` from `IndexView`. `AnnotationsDiscovery` — framework-neutral bean discovery (scans index → creates GoalCompilers + FaultPolicies → returns `List<BeanRegistration>`). Used by both Quarkus deployment and Spring auto-config. |
| `annotations/deployment/` | `casehub-desiredstate-annotations-deployment` | `io.casehub.desiredstate.annotations.deployment` | Quarkus build extension: Jandex scan, validation, Gizmo impl generation, `SyntheticBeanBuildItem` registration for GoalCompiler (`@Default` + `@DesiredStateQualifier`) and ThresholdFaultPolicy beans. Cross-model validation via `MergedGraph`. |
| `annotations/spring/` | `casehub-desiredstate-annotations-spring` | `io.casehub.desiredstate.annotations.spring` | Spring `@AutoConfiguration` — Jandex-at-startup scan via `DescriptorScanner`, `GoalCompilerFactory` bean registration. Reads `META-INF/jandex.idx` from classpath JARs. |
| `examples/pipeline-annotated/` | `casehub-desiredstate-example-pipeline-annotated` | `io.casehub.desiredstate.example.pipeline.annotated` | Pipeline Annotated — annotation-driven medallion architecture (Bronze/Silver/Gold), demonstrating `@DesiredState`, `@Node`, `@DependsOn`, `@FaultPolicyDef` with two-tier escalation, `@GraphRule` (monitoring rule), `@GraphInvariant` (upstream dependency check), `@Tier(nodeType)`. Side-by-side companion to `examples/pipeline/`. |
| `yaml/runtime/` | `casehub-desiredstate-yaml` | `io.casehub.desiredstate.yaml` | YAML surface — Jackson-based YAML→GraphDescriptor deserializer, `NodeSpecRegistry`, `VariableResolver`, `YamlGraphRecorder` (Quarkus `@Recorder` — inlined compilation with `ObjectVariableSource` typed resolution and CSV `ForEachExpander` dispatch), `YamlGoalCompilerFactory` (framework-neutral factory: `YamlGraph → GoalCompiler`), `YamlDiscovery` (framework-neutral bean discovery: YAML graphs → GoalCompilers + FaultPolicies → `List<BeanRegistration>`), `DesiredStateModuleBridge`, `YamlNodeForEachAdapter`, `YamlGraphSerializer` (serialize discovered resources as desired-state YAML). YAML model types: `YamlGraph`, `YamlNode`, `YamlDesiredState`, `YamlOrderingConstraint`. |
| `yaml/deployment/` | `casehub-desiredstate-yaml-deployment` | `io.casehub.desiredstate.yaml.deployment` | Quarkus build extension: classpath YAML discovery at `META-INF/desiredstate/*.yaml`, `@NodeTypeId` registry scan, build-time validation, `VariablePrefixRewriter` normalization, `GoalCompiler<Void>` bean registration. |
| `yaml/spring/` | `casehub-desiredstate-yaml-spring` | `io.casehub.desiredstate.yaml.spring` | Spring `@AutoConfiguration` — classpath YAML discovery (`META-INF/desiredstate/*.yaml`), `YamlGoalCompilerFactory` GoalCompiler registration. |
| `examples/pipeline-yaml/` | `casehub-desiredstate-example-pipeline-yaml` | `io.casehub.desiredstate.example.pipeline.yaml` | Pipeline YAML — YAML-driven medallion architecture (Bronze/Silver/Gold), side-by-side companion to `examples/pipeline-annotated/`. Reuses NodeSpec implementations from `examples/pipeline/`. |
| `ts-dsl/runtime/` | `casehub-desiredstate-ts` | `io.casehub.desiredstate.ts` | TypeScript DSL surface — `TsGraphRecorder` (Quarkus `@Recorder` — delegates to `TsGoalCompilerFactory`), `TsGoalCompilerFactory` (framework-neutral factory: `TsEnvelope → GoalCompiler`), `TsDslDiscovery` (framework-neutral bean discovery: TS envelopes → GoalCompilers → `List<BeanRegistration>`). Envelope model records: `TsEnvelope`, `TsEnvelopeNode`, `TsLifecycleEnvelope`, `TsEnvelopePhase`, `TsOrderingConstraint`. |
| `ts-dsl/deployment/` | `casehub-desiredstate-ts-deployment` | `io.casehub.desiredstate.ts.deployment` | Quarkus build extension: classpath discovery of `.ts`/`.ds.json` files at `META-INF/desiredstate/`, `@NodeTypeId` registry scan, build-time validation, `GoalCompiler<Void>` bean registration. Consumes `AdditionalRulesBuildItem` for cross-surface rule delivery. |
| `ts-dsl/spring/` | `casehub-desiredstate-ts-spring` | `io.casehub.desiredstate.ts.spring` | Spring `@AutoConfiguration` — classpath JSON discovery (`META-INF/desiredstate/*.ds.json`), `TsGoalCompilerFactory` GoalCompiler registration. |
| `ts-dsl/sdk/` | npm: `@casehub/desiredstate` | — | TypeScript SDK — `defineGraph()`, `defineLifecycle()`, `node()` helper with `NodeTypeMap` discriminated union for spec autocomplete. Envelope transformation (nodes map→array, dependsOn→dependencies). |
| `examples/pipeline-ts/` | `casehub-desiredstate-example-pipeline-ts` | `io.casehub.desiredstate.example.pipeline.ts` | Pipeline TypeScript — TS-declared medallion pipeline with cross-surface `@GraphRule` monitoring. Side-by-side companion to `examples/pipeline-yaml/`. |
| `examples/plugin-yaml/` | `casehub-desiredstate-example-plugin-yaml` | `io.casehub.desiredstate.example.plugin.yaml` | Plugin YAML — monitoring-endpoint YAML plugin with provision, deprovision, suspend, resume, actual-state, fault policy, CBR, and RAS. Teaching example for the YAML plugin surface. |
| `plugin/api/` | `casehub-desiredstate-plugin-api` | `io.casehub.desiredstate.plugin.api` | `YamlNodeSpec` (NodeSpec adapter for YAML-declared types). Depends on `casehub-platform-yaml-step-core` — re-exports step pipeline SPI (`StepPrimitive`, `StepResult`, `StepContext`, `StepParameters`, `ExpressionEvaluator`) transitively. |
| `plugin/runtime/` | `casehub-desiredstate-plugin` | `io.casehub.desiredstate.plugin.runtime` | Plugin YAML model (`PluginModel`, `PluginParser`, `PluginHeader`, `PluginSpecSchema`, `PluginFieldDef`, `PluginProvisionerDef`, `PluginFaultPolicyDef`, `PluginCbrDef`, `PluginRasDef`), domain primitives as `@Plugin` records (`CompareStatePlugin`, `GraphqlCallPlugin`, `JsonExtractPlugin`, `ApprovalGatePlugin` — APT-registered via `AptPluginSource`), variable resolution (`SpecVariableSource`, `AuthVariableSource`, `PluginResolverFactory`), `PluginRuntimeBeans` (CDI: `@Produces @DefaultBean` for `PluginRegistry`, `StepRunner`, `NodeProvisioner`, `ActualStateAdapter`), `PluginSpecValidator` (runtime field-value validation of `Map<String, Object>` against `PluginSpecSchema` — required, type, pattern, min/max, minLength/maxLength, enum values, list minItems/maxItems, map valueType; collects all errors), `YamlPluginProvisioner`, `YamlPluginActualStateAdapter`, `ActualStateStepExecutor` (domain adapter: `StepResult` → `NodeStatus`), `PluginDescriptor`, `PluginDiscovery` (framework-neutral: `discover()` for descriptors only, `discoverAll()` for full SPI surface — NodeProvisioner, ActualStateAdapter, RAS, CBR), `CbrPluginMetadata`, `YamlPluginRasRegistrar`. Step execution infrastructure (`StructuralStepEvaluator`, `CatalogStepRunner`, `CompositePluginRegistry`, `PluginScanner`) provided by `casehub-platform-yaml-step-runtime`. Quarkus library. |
| `plugin/deployment/` | `casehub-desiredstate-plugin-deployment` | `io.casehub.desiredstate.plugin.deployment` | Quarkus build extension: plugin YAML discovery at `META-INF/desiredstate/plugins/*.yaml`, `YamlPluginProcessor` (spec schema validation, primitive registry, interpolation reference validation, type conflict detection, typo suggestions), `PluginBuildItem`, compound primitive expansion. |
| `plugin/spring/` | `casehub-desiredstate-plugin-spring` | `io.casehub.desiredstate.plugin.spring` | Spring `@AutoConfiguration` — classpath plugin YAML discovery (`META-INF/desiredstate/plugins/*.yaml`), plugin model registration. `@Bean @ConditionalOnMissingBean` for `PluginRegistry` and `StepRunner`. |
| `plugin/testing/` | `casehub-desiredstate-plugin-testing` | `io.casehub.desiredstate.plugin.testing` | YAML plugin test framework — `PluginTestExtension` (JUnit5 `@RegisterExtension`), `PluginTestYamlParser`, `PluginTestRunner`, `PluginTestAssertions`, `FaultInjectingStepRunner`. Infrastructure: `HttpMockInfrastructure` (embedded WireMock), `ShellSandboxInfrastructure`. `PluginValidator` (extracted from deployment). Test scope only. |
| `bridge/api/` | `casehub-desiredstate-bridge-api` | `io.casehub.desiredstate.bridge` | Bridge SPI — `BridgeProvider`, `PlanCapable`, `SuspendCapable`, `ImportCapable`, `DiscoveryCapable` (mixin — enumerate existing resources by type), `BridgeConnector`, `BridgeOperation`, request/response types (`BridgeRequest`, `BridgeResult`, `BridgeImportResult`, `BridgeStateResult`, `BridgePlan`, `DiscoveredResource`), `BridgeNodeSpec` (NodeSpec impl wrapping `Map<String, Object>`, `importId()` accessor for import support), descriptor records (`BridgeDescriptor`, `BridgeTypeDescriptor`, `BridgeLifecycleConfig`), enums (`BridgeErrorCategory`, `ChangeAction`, `LifecycleMode`, `HealthCheckType`, `RestartPolicyType`, `BackoffStrategy`). |
| `bridge/runtime/` | `casehub-desiredstate-bridge` | `io.casehub.desiredstate.bridge.runtime` | Bridge runtime — `BridgeProvisioner` (implements `NodeProvisioner`, delegates to `BridgeProvider` SPI, supports `PlanCapable`, `SuspendCapable`, and `ImportCapable` mixins — import path seeds `BridgeOutputStateStore` from cloud state when `importId` is set and no state exists), `BridgeActualStateAdapter` (implements `ActualStateAdapter` with manifest-driven state mapping), `BridgeDiscoveryAdapter` (implements `DiscoveryAdapter`, translates `DiscoveredResource` → `DiscoveredNode`), `BridgeDiscovery` (manifest → `BeanRegistration`, conditional `BridgeDiscoveryAdapter` registration when provider implements `DiscoveryCapable`), `BridgeManifestParser` (YAML → `BridgeDescriptor`). |
| `bridge/deployment/` | `casehub-desiredstate-bridge-deployment` | `io.casehub.desiredstate.bridge.deployment` | Quarkus build extension: `META-INF/desiredstate/bridges/*.yaml` discovery, native image resource registration. |
| `bridge/spring/` | `casehub-desiredstate-bridge-spring` | `io.casehub.desiredstate.bridge.spring` | Spring `@AutoConfiguration` — classpath bridge YAML discovery, `BridgeDiscovery` bean registration via `SmartInitializingSingleton`. |
| `bridge/testing/` | `casehub-desiredstate-bridge-testing` | `io.casehub.desiredstate.bridge.testing` | Bridge adapter test framework — `MockBridgeProvider` (with fault injection), `MockPlanCapableBridgeProvider`, `MockSuspendCapableBridgeProvider`, `MockImportCapableBridgeProvider`, TCK contract tests (`BridgeProviderContractTest`, `PlanCapableContractTest`, `SuspendCapableContractTest`, `ImportCapableContractTest`), `BridgeTestExtension` (JUnit5). **Test scope only.** |
| `bridge/ansible/` | `casehub-desiredstate-bridge-ansible` | `io.casehub.desiredstate.bridge.ansible` | Ansible collection bridge adapter — CLI-based module execution via `ansible-playbook` with JSON callback. `AnsibleBridgeProvider` implements `BridgeProvider` + `ImportCapable` + `PlanCapable`. Manifest YAML extension with `ansible:` blocks for per-type module config (provision/deprovision/info modules, output/drift keys). `AnsibleManifestExtensionParser`, `PlaybookGenerator`, `AnsibleOutputParser`, `InventoryGenerator`, `AnsibleProcess` (temp file security), `AnsibleErrorClassifier` (TRANSIENT default). |
| `bridge/terraform/` | `casehub-desiredstate-bridge-terraform` | `io.casehub.desiredstate.bridge.terraform` | Terraform/OpenTofu bridge adapter — go-plugin gRPC protocol (v5/v6), zero-config schema discovery from provider binary. `TerraformBridgeProvider` implements `BridgeProvider` + `PlanCapable` + `ImportCapable`. Per-tenant process isolation via `TenantProviderRegistry` with config-hash routing and idle eviction. `ProviderProcessManager` (binary lifecycle + gRPC channel), `GoPluginHost` (go-plugin handshake, mTLS setup, Unix domain socket), `TerraformProtocol`/`TerraformProtocolFactory` (v5/v6 adapters), `CtyDecoder`/`CtyEncoder` (cty↔Java msgpack), `SchemaTranslator` (`ProviderSchema` → `DiscoveredType` with NodeType `tf:namespace/type:resource`), `SchemaCache` (filesystem JSON), `ProviderRegistryClient` (registry download + SHA256 + GPG verification), `GpgSignatureVerifier`, `PluginCertificateGenerator` (ephemeral mTLS certs), `TerraformErrorClassifier` (AUTH/PERMANENT/TRANSIENT), `PlatformDetector`, `ConfigHasher`. |
| `goal/api/` | `casehub-desiredstate-goal-api` | `io.casehub.desiredstate.goal` | Goal model: `GoalDefinition`, `GoalPlanner` SPI, `GoalRegistry` SPI (includes `resolutionCandidates()` default method — all providers for a capability with availability status), `GoalStateEvaluator` SPI, `GoalRequirement` (sealed: `Named`, `Capability`), `ResolvedGoal`, `ResolvedGoalGraph`, `ResolutionCandidate`, `ConditionProbe`. |
| `goal/core/` | `casehub-desiredstate-goal-core` | `io.casehub.desiredstate.goal` | `InMemoryGoalRegistry` — capability-based lookup, priority ordering. `ResolutionChanged` — framework-neutral event record shared by CDI and Spring invalidation wiring. |
| `goal/resolver/` | `casehub-desiredstate-goal-resolver` | `io.casehub.desiredstate.goal.resolver` | `BackwardChainingGoalPlanner` — simple backward-chaining `GoalPlanner`. Walks requires graph recursively, resolves capabilities by priority, detects cycles. Ignores GOAP fields (cost, effects). |
| `goal/planner-goap/` | `casehub-desiredstate-goal-planner-goap` | `io.casehub.desiredstate.goal.planner.goap` | GOAP A* planner `GoalPlanner` implementation. `GoapGoalPlanner` (`@ApplicationScoped`, displaces `@DefaultBean` backward-chaining producer). `GoapPlanner` (A* search with backward pruning, forward simulation, ternary world state). `GoapAction`, `GoapWorldState`, `Condition`, `CostFunction`, `PlannerConfig`. Falls back to `BackwardChainingGoalPlanner` for goals without GOAP metadata. |
| `goal/planner-goap-spring/` | `casehub-desiredstate-goal-planner-goap-spring` | `io.casehub.desiredstate.goal.planner.goap.spring` | Spring `@AutoConfiguration` for `GoapGoalPlanner`. `@AutoConfigureBefore(GoalAutoConfiguration.class)` ensures GOAP planner displaces `@ConditionalOnMissingBean` default. |
| `goal/yaml/` | `casehub-desiredstate-goal-yaml` | `io.casehub.desiredstate.goal.yaml` | `GoalYamlParser` (YAML→GoalDefinition), `GoalDiscovery` (classpath scan `META-INF/desiredstate/goals/`). |
| `goal/annotations/` | `casehub-desiredstate-goal-annotations` | `io.casehub.desiredstate.goal.annotations` | `@Goal`, `@Achieve`, `@Provides`, `@Requires`, `@SatisfiedWhen`, `GoalAnnotationScanner`. |
| `goal/probe/` | `casehub-desiredstate-goal-probe` | `io.casehub.desiredstate.goal.probe` | `ConditionProbeEvaluator` — bridges `GoalStateEvaluator` to Plugin step execution. |
| `goal/adapter-ds/` | `casehub-desiredstate-goal-adapter` | `io.casehub.desiredstate.goal.adapter` | `GoalGraphCompiler` — converts resolved goals into `DesiredStateGraph`, embeds `resolvedOutputs` from `GoalResolutionStore`. `GoalNodeSpec` — `NodeSpec` wrapping `GoalDefinition` + `resolvedOutputs`. `GoalNodeProvisioner` — executes `achieve` steps on provision, `rollback` steps on deprovision (best-effort) with old output values as `${var.name}` variables. |
| `goal/adapter-playbook/` | `casehub-desiredstate-goal-playbook` | `io.casehub.desiredstate.goal.playbook` | `GoalPreFlightAdapter` — converts resolved goals into flat step sequence for playbook execution. |
| `goal/runtime/` | `casehub-desiredstate-goal-runtime` | `io.casehub.desiredstate.goal.runtime` | `GoalRuntimeBeans` — CDI wiring: `@Produces @DefaultBean` for `GoalPlanner`, `GoalRegistry`, `GoalStateEvaluator`. Startup classpath discovery. |
| `goal/runtime-spring/` | `casehub-desiredstate-goal-spring` | `io.casehub.desiredstate.goal.spring` | Spring `@AutoConfiguration` — `GoalPlanner`, `GoalRegistry`, `GoalStateEvaluator` beans with `@ConditionalOnMissingBean`. `ResolutionChangeStoreBeanPostProcessor` (wraps `GoalResolutionStore` with change detection + `ApplicationEventPublisher`), `SpringGoalInvalidationObserver` (`@EventListener` for `ResolutionChanged` with per-tenant cascade + single-threaded executor serialization), `SpringResolutionChangeDecorator` (`GoalResolutionStore` wrapper with `suppressCascade`). |
| `persistence-jpa-common/` | `casehub-desiredstate-persistence-jpa-common` | `io.casehub.desiredstate.persistence.jpa` | Shared JPA entities (FaultCountEntity, ReconciliationStateEntity) + GraphSerializer. Used by both Quarkus and Spring JPA modules. |
| `persistence-jpa/` | `casehub-desiredstate-persistence-jpa` | `io.casehub.desiredstate.persistence.jpa` | Quarkus CDI wiring — JPA-backed FaultCountStore + ReconciliationStateStore. Depends on persistence-jpa-common for entities. Tier 2 in CDI priority ladder. Flyway migration at `db/desiredstate/migration/`. |
| `persistence-spring-jpa/` | `casehub-desiredstate-persistence-spring-jpa` | `io.casehub.desiredstate.persistence.jpa` | Spring JPA `FaultCountStore` + `ReconciliationStateStore`. `@AutoConfiguration` + `@ConditionalOnMissingBean`. Depends on persistence-jpa-common for entities. |
| `ras-adapter/` | `casehub-desiredstate-ras` | `io.casehub.desiredstate.ras` | RAS bridge — Ganglia for reconciliation patterns, situation definitions, correlation key extraction for zone-level aggregate detection. |
| `eidos/` | `casehub-desiredstate-eidos` | `io.casehub.eidos.org.runtime` | Eidos org reconciliation bridge — depends on `runtime-core`. Intent store: `OrgGoal` (top-level, `List<OrgUnitGoal>` + `List<AgentRelationship>`), `OrgGoalStore` SPI (`InMemoryOrgGoalStore` default). `OrgUnitGoal` carries per-unit desired instance state (`desiredMembers`, `desiredRoles` (`DesiredRoleAdoption`), `desiredMissions` (`DesiredMissionCommitment`)) with copy-on-write mutation methods. `OrgGoalCompiler` compiles `OrgGoal` → `DesiredStateGraph` (node per unit/relationship, `OrgUnitNodeSpec` extended with desired instance fields). `DesiredStateGroupLifecycleService` — desired-state-first: every mutation routes through `OrgGoal` → `OrgGoalCompiler` → `ReconciliationLoop` CAS (first mutation per tenant starts loop via `LifecycleManager.start()`; `OrgGoalStore` persisted only after CAS success). `CreateGroupResult` returned from `createGroup`/`proposeGroup` (synthetic `GroupInstance` for interface compat). `OrgNodeProvisioner` (thin delegator — routes provision/deprovision to package-private `materializeUnit`/`dematerializeUnit`/`materializeRelationship`/`dematerializeRelationship` on `DesiredStateGroupLifecycleService`; no direct store access). `OrgBootstrap` — desired-state-first startup: collects `OrgRegistrar` definitions → builds `OrgGoal` per tenant → compiles → starts `LifecycleManager`; persisted `OrgGoalStore` takes precedence on restart. Per-society `ReentrantLock` (`ConcurrentHashMap<String, ReentrantLock>` keyed by `tenancyId:unitId`) serialises all mutations to the same group. `changeTopology` transitions through `REORGANISING` state (blocks concurrent mutations, rollback on failure). `DesiredStateOrgAdapter` (maps `GroupLifecycleState` → `NodeStatus`, `REORGANISING` → `DRIFTED`), `OrgDriftPolicy` (`@Priority(100)` — autonomous topology changes exempted when `selfDetermination > 0.7`), `OrgFaultPolicy` (`ThresholdFaultPolicy`: tier 1 at 3 → `org:review`, tier 2 at 5 → `org:human-review`), `OrgPlanApprovalPolicy` (plan-level approval by selfDetermination), `EmergencePromotionListener` (delegates to `DesiredStateGroupLifecycleService.createGroupFromUnit()`; topology from dominant relation: COMPLEMENTARY→hive, SHARED_INTEREST→mesh, COACTIVE/SHARED_SIGNAL→swarm). Node types: `org:unit`, `org:relationship`, `org:review`, `org:human-review`. `selfDetermination < 0.3` → `HumanGating.ALL`. |

## Core SPIs (api/)

| SPI | Signature | Domain responsibility |
|-----|-----------|----------------------|
| `GoalCompiler<G>` | `compile(G goals, DesiredStateGraphFactory) → CompilationResult` | Translate goal declaration into node graph or phase sequence |
| `ActualStateAdapter` | `readActual(DesiredStateGraph, String tenancyId) → ActualState` | Read current reality from domain sources |
| `DiscoveryAdapter` | `handledTypes() → Set<NodeType>`, `discover(Set<NodeType>, String) → List<DiscoveredNode>` | Graph-less resource enumeration by type — brownfield discovery |
| `ActualStateAdapter` | `handledTypes() → Set<NodeType>` | Declare node types this adapter handles (abstract — no default) |
| `ActualStateAdapterRouter` | `readActual(DesiredStateGraph, String tenancyId) → ActualState` | Route readActual calls to the correct adapter by NodeType |
| `ActualStateAdapterRouter` | `allHandledTypes() → Set<NodeType>` | Get all node types handled by registered adapters |
| `MergedEventSource` | `stream() → Multi<StateEvent>` | Composed event stream from multiple domain EventSource beans |
| `NodeProvisioner` | `handledTypes() → Set<NodeType>` | Declare node types this provisioner handles (abstract — no default) |
| `NodeProvisioner` | `resyncInterval() → Duration` | Declare resync interval for handled types (default: 5 minutes) |
| `NodeProvisioner` | `provision(DesiredNode, ProvisionContext) → ProvisionResult` | Create/update a single node |
| `NodeProvisioner` | `deprovision(DesiredNode, DeprovisionContext) → DeprovisionResult` | Remove a single node |
| `NodeProvisioner` | `default suspend(DesiredNode, SuspendContext) → SuspendResult` | Suspend a node (opt-in — default returns Failed) |
| `NodeProvisioner` | `default resume(DesiredNode, ResumeContext) → ResumeResult` | Resume a suspended node (opt-in — default returns Failed) |
| `NodeProvisioner` | `default supportsStatefulLifecycle() → boolean` | Declare stateful lifecycle support (default false). Runtime uses stateless path (deprovision/provision) when false |
| `NodeProvisionerRouter` | `provision(DesiredNode, ProvisionContext) → ProvisionResult` | Route provision calls to the correct provisioner by NodeType |
| `NodeProvisionerRouter` | `deprovision(DesiredNode, DeprovisionContext) → DeprovisionResult` | Route deprovision calls to the correct provisioner by NodeType |
| `NodeProvisionerRouter` | `resyncIntervalFor(NodeType) → Duration` | Get effective resync interval for a type (provisioner default or Preferences override) |
| `NodeProvisionerRouter` | `suspend(DesiredNode, SuspendContext) → SuspendResult` | Route suspend to correct provisioner by NodeType |
| `NodeProvisionerRouter` | `resume(DesiredNode, ResumeContext) → ResumeResult` | Route resume to correct provisioner by NodeType |
| `NodeProvisionerRouter` | `supportsStatefulLifecycle(NodeType) → boolean` | Check if provisioner for type supports stateful lifecycle |
| `FaultPolicy` | `onFault(String tenancyId, FaultEvent, DesiredStateGraph, ActualState) → List<GraphMutation>` | Mutate graph in response to fault (with actual state visibility). `addReviewNode(ReviewSpecFactory) → TypedFaultPolicy` static factory — creates review node with dependency edge to faulted node, ID derived from `NodeType.value()`. Runtime consistency assertion guards probe-vs-actual NodeType mismatch. `default resetCount(tenancyId, NodeId)` — no-op; `ThresholdFaultPolicy` overrides to reset namespace-scoped count. Called by `FaultPolicyEvaluator.resetFaultCounts()` |
| `FaultCountStore` | `incrementAndGet(namespace, tenancyId, nodeId) → int`, `getCount(...)`, `reset(...)`, `remove(...)`, `evict(namespace, tenancyId, retainedNodes)`, `evictAcrossNamespaces(tenancyId, retainedNodes)` | Pluggable fault count storage — namespace-scoped, tenant-isolated. `evictAcrossNamespaces` for cross-namespace bulk eviction of removed nodes |
| `DriftPolicy` | `evaluate(NodeId, NodeStatus, DesiredNode, DriftContext) → DriftDecision` | Pre-planning drift filter — decides whether drifted nodes should be reconciled or exempted. Evaluated inside `detectDrift()` before FaultEvent creation. Beans must declare `@Priority` for deterministic first-EXEMPT-wins ordering |
| `ExemptionStore` | `grant(tenancyId, nodeId, Exemption)`, `revoke(tenancyId, nodeId)`, `get(tenancyId, nodeId) → Optional<Exemption>`, `getActive(tenancyId) → Map`, `evict(tenancyId, retainedNodes)` | Pluggable exemption storage — key=(tenancyId, nodeId), one active exemption per node. Default: `InMemoryExemptionStore` |
| `ReconciliationStateStore` | `store(tenancyId, DesiredStateGraph)`, `load(tenancyId) → Optional<DesiredStateGraph>`, `remove(tenancyId)` | Pluggable storage for last-reconciled desired graph per tenant. Used by TransitionPlanner to resolve orphan node specs during deprovision. Default: `InMemoryReconciliationStateStore` |
| `EventSource` | `stream() → Multi<StateEvent>` | Stream actual-state events into reconciliation loop |
| `TransitionExecutor` | `execute(TransitionPlan, String tenancyId) → TransitionResult` | Execute a transition plan (SPI'd — simple or case-backed) |
| `HumanNodeHandler` | `onProvision(DesiredNode, ProvisionContext) → StepOutcome` | Handle human-gated nodes during provision (called when `requiresHuman(PROVISION)`) |
| `HumanNodeHandler` | `default onDeprovision(DesiredNode, DeprovisionContext) → StepOutcome` | Handle human-gated nodes during deprovision (default: Skipped; called when `requiresHuman(DEPROVISION)`) |
| `HumanNodeHandler` | `default onSuspend(DesiredNode, SuspendContext) → StepOutcome` | Handle human-gated nodes during suspend (default: Skipped) |
| `HumanNodeHandler` | `default onResume(DesiredNode, ResumeContext) → StepOutcome` | Handle human-gated nodes during resume (default: Skipped) |
| `PendingApprovalHandler` | `check(DesiredNode, StepAction, String tenancyId) → ApprovalCheckResult` | Track approval lifecycle for provisioner-initiated PendingApproval requests |
| `SituationRecompiler` | `recompile(String tenancyId, DesiredStateGraph, ActualState, ActiveSituation, DesiredStateGraphFactory) → Optional<CompilationResult>` | Situation-driven graph recompilation — independent of GoalCompiler. `priority()` default method for chain ordering |
| `NodeSpecFactory` | `create(Map<String, Object> specMap) → NodeSpec` | Pluggable NodeSpec creation from raw spec map — `@FunctionalInterface`. DirectCast (Jackson) is the default; domains override for wrapping (e.g. InfraWrappingFactory) |
| `NodeSpecFactoryProvider` | `provide() → Map<String, NodeSpecFactory>` | CDI-discoverable SPI — registers factories by type name. Providers discovered via Jandex at build time, instantiated at RUNTIME_INIT |
| `ConfigurationRetriever` | `retrieve(RetrievalContext, int maxResults) → List<RetrievedConfiguration>` | CBR Retrieve — find similar past configurations by fault/situation context |
| `ConfigurationAdapter` | `adapt(RetrievedConfiguration, RetrievalContext) → Optional<AdaptedConfiguration>` | CBR Reuse — adapt retrieved configuration to current context |
| `ReconciliationListener` | `onReconciliationCycleCompleted(String tenancyId, DesiredStateGraph, ActualState)` | Per-tenant post-cycle callback for lifecycle phase completion checks |
| `GlobalReconciliationListener` | `onReconciliationCycleCompleted(String tenancyId, DesiredStateGraph, ActualState)`, `default onTenantStopped(String tenancyId)` | Application-scoped post-cycle callback — CDI-discovered, fires for all tenants. `onTenantStopped` fires during stop for cleanup. Fires only from full `reconcile()`, not from type-filtered `reconcileTypes()` |
| `CompletionCondition` | `isComplete(DesiredStateGraph, ActualState) → boolean` | Predicate for lifecycle phase completion |
| `CompletionCondition` | `allSatisfied() → CompletionCondition` | Static — target-status-aware: ACTIVE→PRESENT, SUSPENDED→SUSPENDED. Use instead of `allPresent()` when graph contains suspended nodes |
| `PlanApprovalPolicy` | `evaluate(TransitionPlan, String tenancyId) → PlanApprovalDecision` | Evaluate whether a transition plan requires approval before execution |
| `PlanApprovalHandler` | `submit(TransitionPlan, String, String) → String`, `check(String, String) → ApprovalCheckResult`, `cancel(String, String) → void` | External approval lifecycle — submit for review, poll status, cancel stale plans |
| `DesiredStateGraph` | query + mutation + `filterByTypes(Set<NodeType>)` + `orderingConstraints()` + `withOrderingConstraints(Set<OrderingConstraint>)` methods | SPI interface — graph backing store is pluggable. `filterByTypes` is a default method using subtractive approach via `withoutNode()` |
| `DesiredStateGraphFactory` | `empty()`, `of(nodes, deps)`, `of(nodes, deps, orderingConstraints)` | Creates graph instances |

## Core Runtime Types

| Type | Purpose |
|------|---------|
| `BeanRegistration` | Record — `name`, `type`, `instance`. Framework-neutral return type for discovery classes (AnnotationsDiscovery, YamlDiscovery, TsDslDiscovery, PluginDiscovery). Spring auto-configs iterate and call `registerBean()` |
| `CompilationResult` | Sealed — `SingleGraph(DesiredStateGraph)` \| `Lifecycle(List<Phase>)`. Returned by GoalCompiler.compile() |
| `Phase` | `id`, `graph`, `completionCondition`. Successor sequence is list ordering |
| `LifecycleManager` | `@ApplicationScoped` — orchestrates phase transitions via CAS. `start()`, `stop()`, `updateDesired()`, `compareAndSetDesired()` |
| `TargetStatus` | Enum — `ACTIVE` (default), `SUSPENDED`. GoalCompiler declares lifecycle intent per node |
| `DesiredNode` | `id`, `type`, `spec` (opaque domain payload), `humanGating` (per-action enum), `targetStatus` (lifecycle intent, default ACTIVE). `requiresHuman(StepAction)` and `requiresHuman()` merge node + spec gating |
| `HumanGating` | Enum — `NONE`, `PROVISION_ONLY`, `DEPROVISION_ONLY`, `SUSPEND_ONLY`, `RESUME_ONLY`, `ALL`. `requiresHuman(StepAction)`, `any()`, `merge(HumanGating)` |
| `NodeSpec` | Marker interface — domains implement with typed records. `humanGating()` default returns `NONE` |
| `NodeId`, `NodeType`, `Dependency` | Value types for graph identity and edges |
| `TransitionPlan` | Four-phase layered steps — `removals`, `suspensions`, `resumptions`, `additions` as `List<List<OrderedStep>>` (BFS layers). `flatRemovals()`/`flatSuspensions()`/`flatResumptions()`/`flatAdditions()` for sequential iteration. `before`/`after` graphs. Execution order: removals → suspensions → resumptions → additions. Backward-compatible constructors wrap flat lists as single-layer |
| `TransitionResult` | Per-node `StepOutcome` map (Succeeded/AlreadyConverged/Failed/Skipped/Rejected) |
| `ActualState` | Map of `NodeId → NodeStatus` (PRESENT/ABSENT/DEGRADED/UNKNOWN/SUSPENDED) |
| `ReconciliationResult` | `resolved`, `drifted`, `faulted` node sets + `mutations` |
| `FaultEvent` | Node + `FaultType` + detail. `FaultType` enum includes `PLAN_REJECTED` |
| `ThresholdFaultPolicy` | Reusable `FaultPolicy` (api module) — counts faults per node via pluggable `FaultCountStore` SPI. Multi-tier escalation with graph-presence guards via `dependentsOf()`. Builder: faultTypes, nodeTypes, ignoreTypes, tier(threshold, TypedFaultPolicy), faultCountStore, namespace. Auto-ignore tier nodeTypes via `action.outputNodeType()`. First-match-wins evaluation (highest tier first). `resetCount(tenancyId, nodeId)` for external recovery-reset. Lazy eviction on fault for removed nodes. Default `InMemoryFaultCountStore` |
| `InMemoryFaultCountStore` | Default `FaultCountStore` — `ConcurrentHashMap` with `(namespace, tenancyId, nodeId)` composite key. Thread-safe. In `api/` (builder default, not CDI-managed) |
| `DriftPolicyEngine` | First-EXEMPT-wins aggregation of `DriftPolicy` beans by `@Priority`. Evaluated in `detectDrift()` before FaultEvent creation |
| `DriftDecision` | Sealed — `Reconcile` \| `Exempt(ExemptionSpec)`. Returned by `DriftPolicy.evaluate()` |
| `DriftContext` | `tenancyId` + `DesiredStateGraph` + `ActualState`. Passed to `DriftPolicy.evaluate()`. Graph is the working graph (filtered in `reconcileTypes()`) |
| `ExemptionSpec` | `revertCondition` + `metadata`. Carried in `DriftDecision.Exempt` |
| `RevertMode` | Enum — `DURATION`, `SCHEDULE`, `STATUS_CHANGE`, `NEVER`. Derived via `RevertCondition.mode()` |
| `RevertCondition` | Sealed — `OnDuration(Duration)` \| `OnSchedule(String)` \| `OnStatusChange(Set<NodeStatus>)` \| `Never`. `mode()` default method returns corresponding `RevertMode` |
| `Exemption` | `nodeId` + `ExemptionSpec` + `grantedAt` + `expiresAt`. `shouldRevert(Instant, NodeStatus)` pattern-matches on `RevertCondition` |
| `InMemoryExemptionStore` | Default `ExemptionStore` — `ConcurrentHashMap` with `(tenancyId, nodeId)` composite key. Thread-safe. In `api/` (builder default, not CDI-managed) |
| `DefaultExemptionStore` | `@DefaultBean @ApplicationScoped` — CDI fallback wrapping `InMemoryExemptionStore`. Yields to JPA store when persistence module on classpath |
| `ExemptionEvictionListener` | `@ApplicationScoped` `GlobalReconciliationListener` — calls `exemptionStore.evict()` after each cycle and on tenant stop. Same pattern as `FaultCountEvictionListener` |
| `NodeDriftExemptedData` | CloudEvent data — per-node drift exemption with `revertMode`, `revertCondition` |
| `TypedFaultPolicy` | Sub-interface of `FaultPolicy` — `outputNodeType()` carries the output `NodeType`. `of(NodeType, FaultPolicy)` wraps any policy. `addReviewNode` returns this type |
| `ReviewSpecFactory` | `(FaultEvent, DesiredStateGraph) → NodeSpec` callback for `FaultPolicy.addReviewNode()`. `default nodeType()` probes the factory at construction time; domain factories override with constant |
| `GraphMutation<N>` | Sealed generic interface — `AddNode<N>(String id, N node)`, `RemoveNode<N>(String id)`, `UpdateNode<N>(String id, N adaptedNode)`, `AddEdge<N>(String from, String to)`, `RemoveEdge<N>(String from, String to)`. `targetNodeId()` returns `String` (null for edge mutations). All desiredstate consumers use `GraphMutation<DesiredNode>` |
| `GraphMutations` | Static utility (api module) — `addNodeDependingOn(DesiredNode, NodeId)` returns `List<GraphMutation<DesiredNode>>` (`[AddNode, AddEdge]`). Common pattern for adding a node with a dependency edge to an existing node |
| `ProvisionContext` | `tenancyId` + `DesiredStateGraph` + optional `PlanApproval` (re-entry after approval) |
| `DeprovisionContext` | `tenancyId` + `DesiredStateGraph` + optional `PlanApproval` (re-entry after approval) |
| `PlanApproval` | `planReference`, `approvedBy`, `approvedAt` — carried in context on re-entry |
| `ApprovalCheckResult` | Sealed — None / Pending(planReference) / Approved(PlanApproval) / Rejected(planReference, reason) |
| `ProvisionResult` | Sealed — Success / AlreadyConverged / Failed(reason) / PendingApproval(nodeId, planReference). AlreadyConverged signals idempotent no-op — provisioner verified node already matches desired spec |
| `DeprovisionResult` | Sealed — Success / Failed(reason) / PendingApproval(nodeId, planReference) |
| `SuspendResult` | Sealed — Success / Failed(reason) / PendingApproval(nodeId, planReference) |
| `ResumeResult` | Sealed — Success / Failed(reason) / PendingApproval(nodeId, planReference) |
| `SuspendContext` | `tenancyId` + `DesiredStateGraph` + optional `PlanApproval` (re-entry after approval) |
| `ResumeContext` | `tenancyId` + `DesiredStateGraph` + optional `PlanApproval` (re-entry after approval) |
| `StepOutcome` | Sealed — Succeeded / AlreadyConverged / Failed(reason) / Skipped(reason) / Rejected(reason) |
| `OrderingConstraint` | Record — `NodeType before`, `NodeType after`. Type-level ordering for TransitionPlanner BFS. Validated non-null, non-self-referencing |
| `PlanApprovalDecision` | Sealed — `AutoApprove` \| `RequireApproval(reason)`. Returned by `PlanApprovalPolicy.evaluate()` |
| `GateDecision` | Sealed — `Execute(TransitionPlan)` \| `AwaitingApproval(planReference)` \| `Rejected(planReference, reason)`. Returned by `PlanApprovalGate` |
| `PendingPlan` | Record — `TransitionPlan plan`, `String planReference`, `int desiredVersion`. Stored per-tenant in `PlanApprovalGate` |
| `PlanApprovalGate` | `ConcurrentHashMap<String, PendingPlan>` — skip-and-recheck semantics. `checkPending()` polls handler, invalidates on version mismatch. `evaluateNewPlan()` consults policy, stores or auto-approves |
| `PlanAwaitingApprovalData` | CloudEvent data — plan submitted for approval with counts and reason |
| `PlanApprovedData` | CloudEvent data — plan approved with `PlanApproval` |
| `PlanRejectedData` | CloudEvent data — plan rejected with reason |
| `PlanInvalidatedData` | CloudEvent data — plan invalidated (desired state changed while pending) |
| `DefaultNodeProvisionerRouter` | Runtime implementation of NodeProvisionerRouter — builds routing table from all provisioners, validates resync intervals, integrates Preferences overrides |
| `CdiNodeProvisionerRouter` | CDI-wired subclass injecting `Instance<NodeProvisioner>` and `PreferenceProvider` |
| `DefaultActualStateAdapterRouter` | Runtime implementation of ActualStateAdapterRouter — builds routing table from all adapters, dispatches readActual by NodeType, merges results |
| `CdiActualStateAdapterRouter` | CDI-wired subclass injecting `Instance<ActualStateAdapter>` |
| `DefaultFaultCountStore` | `@DefaultBean @ApplicationScoped` — CDI fallback wrapping `InMemoryFaultCountStore`. Yields to `JpaFaultCountStore` when `persistence-jpa` is on classpath. Tier 1a functional fallback |
| `DefaultReconciliationStateStore` | `@DefaultBean @ApplicationScoped` — CDI fallback wrapping `InMemoryReconciliationStateStore`. Durable implementations override via classpath activation |
| `InMemoryReconciliationStateStore` | Default `ReconciliationStateStore` — `ConcurrentHashMap` with `tenancyId` key. Thread-safe. In `api/` (builder default, not CDI-managed) |
| `FaultCountEvictionListener` | `@ApplicationScoped` GlobalReconciliationListener — calls `evictAcrossNamespaces` after each cycle and on tenant stop. CDI-discovered. No namespace registry needed |
| `JpaFaultCountStore` | `@ApplicationScoped` (persistence-jpa/) — JPA-backed FaultCountStore. Portable SQL (H2 MODE=PostgreSQL + PostgreSQL). Flyway migration V1 at `db/desiredstate/migration/` |
| `FaultCountEntity` | JPA entity for `ds_fault_count` table — composite key `(namespace, tenancy_id, node_id)`, count field. `@IdClass(Key.class)` |
| `JpaReconciliationStateStore` | `@ApplicationScoped` (persistence-jpa/) — JPA-backed ReconciliationStateStore. Stores serialized `DesiredStateGraph` as JSON per tenant via `GraphSerializer` (FQCN discriminator for polymorphic `NodeSpec`). Flyway migration V2 at `db/desiredstate/migration/` |
| `ReconciliationStateEntity` | JPA entity for `ds_reconciliation_state` table — `tenancy_id` PK, `graph_json` TEXT, `updated_at` TIMESTAMP |
| `DefaultMergedEventSource` | Runtime implementation of MergedEventSource — merges multiple EventSource streams with per-stream error isolation |
| `CdiMergedEventSource` | CDI-wired subclass injecting `Instance<EventSource>` |
| `DesiredStatePreferenceKeys` | Preference key definitions — `RESYNC_INTERVAL` with per-NodeType sub-key support, `CBR_MIN_RETRIEVAL_CONFIDENCE`, `CBR_MIN_ADAPTATION_CONFIDENCE`, `CBR_MAX_CANDIDATES` |
| `RetrievalContext` | CBR context — `currentGraph`, `actualState`, `faultEvent` or `situation`. Factory methods: `forFault()`, `forSituation()` |
| `RetrievedConfiguration` | Past configuration that worked — `graph`, `confidence`, `sourceId`, `metadata` |
| `AdaptedConfiguration` | Adapted configuration — `graph`, `confidence`, `sourceId` |
| `CbrConfiguration` | CBR thresholds — `minimumRetrievalConfidence`, `minimumAdaptationConfidence`, `maxCandidates` |
| `CbrFaultPolicy` | `@ApplicationScoped` FaultPolicy — CBR retrieve → adapt → diff chain for per-node mutations |
| `CbrSituationRecompiler` | `@ApplicationScoped` SituationRecompiler — CBR retrieve → adapt → CompilationResult for whole-graph replacement. `priority() = Integer.MAX_VALUE` (fallback) |
| `SituationRecompilerEngine` | `@ApplicationScoped` — chain-of-responsibility aggregation of SituationRecompiler beans by priority |
| `GraphDiff` | Public utility — diffs adapted graph fragment against current to produce `List<GraphMutation>`. `targetNodeId()` delegates to `GraphMutation.targetNodeId()`. Scope by NodeType |
| `CbrProposal` | Record — `sourceId`, `path` (FAULT/SITUATION), `affectedNodeIds`, `timestamp`. Tracks what CBR proposed |
| `CbrPath` | Enum — `FAULT`, `SITUATION`. Distinguishes CBR entry path |
| `CbrOutcomeData` | CloudEvent data — CBR outcome with per-node results, success rate, timestamps |
| `CbrEventTypes` | CloudEvent type URI constants for `io.casehub.cbr.*` namespace |
| `CbrProposalTracker` | `@ApplicationScoped` — mediates CBR proposals and reconciliation outcomes. Records proposals, matches against TransitionResult |
| `ReconciliationCompletedData` | CloudEvent data — cycle summary with `suspensionsCount`, `resumptionsCount`, `nodeOutcomes` (nodeId→status label map, omitted above `NODE_OUTCOMES_THRESHOLD`) |
| `NodeFaultedData` | CloudEvent data — per-node fault |
| `NodeDriftedData` | CloudEvent data — per-node drift |
| `NodeRecoveredData` | CloudEvent data — per-node recovery |
| `NodeAlreadyConvergedData` | CloudEvent data — per-node idempotent provision (already at desired spec) |
| `NodeSuspendedData` | CloudEvent data — per-node suspend |
| `NodeResumedData` | CloudEvent data — per-node resume |
| `NodeRollbackInitiatedData` | CloudEvent data — per-node rollback with `nodeId`, `fromVersion`, `toVersion`, `initiatedBy`, `rollbackId` |
| `RollbackManuallyResolvedData` | CloudEvent data — manual rollback resolution with `nodeId`, `resolution`, `resolvedBy`, `timestamp` |
| `RollbackCheckpoint` | Record — `rollbackId`, `fromVersion`, `toVersion`, `initiatedBy`, `startedAt`. Persisted per-tenant for crash recovery |
| `RollbackCheckpointStore` | SPI — `save(tenancyId, RollbackCheckpoint)`, `load(tenancyId)`, `clear(tenancyId)`. Pluggable checkpoint storage. Default: `InMemoryRollbackCheckpointStore` |
| `InMemoryRollbackCheckpointStore` | Default `RollbackCheckpointStore` — `ConcurrentHashMap` with `tenancyId` key. Thread-safe. In `api/` |
| `DefaultRollbackCheckpointStore` | `@DefaultBean @ApplicationScoped` — CDI fallback wrapping `InMemoryRollbackCheckpointStore` |
| `RollbackResolution` | Enum — `MANUALLY_RESOLVED`, `SKIP_CLEANUP`, `FORCE_ABSENT`. Operator resolution for rollback-failed nodes |
| `DesiredStateEventTypes` | CloudEvent type URI constants for `io.casehub.desiredstate.*` namespace. Includes `NODE_ALREADY_CONVERGED`, `NODE_DRIFT_EXEMPTED`, `LIFECYCLE_STATE_ENTERED`, `LIFECYCLE_STATE_EXITED`, `PLAN_AWAITING_APPROVAL`, `PLAN_APPROVED`, `PLAN_REJECTED`, `PLAN_INVALIDATED`, `NODE_ROLLBACK_INITIATED`, `ROLLBACK_MANUALLY_RESOLVED`, `CASCADE_TRIGGERED`, `CASCADE_COMPLETED`, `CASCADE_DOMAIN_RECOMPILED` |
| `NodeLifecycleState` | Enum — `ABSENT`, `PROVISIONING`, `PRESENT`, `DRIFTED`, `DEPROVISIONING`, `SUSPENDING`, `SUSPENDED`, `RESUMING`, `ROLLING_BACK`, `ROLLBACK_FAILED`. `isTransient()` for transient states. `fromNodeStatus(NodeStatus)` for mapping from actual state |
| `TransitionAction` | Sealed interface — `EmitEvent(String eventType)`. Domain-declared actions fired on lifecycle state transitions |
| `NodeLifecycleDefinition` | Record — `nodeType`, `transitions` (Set of from→to), `onEnter`/`onExit` action maps. `supportsSuspendResume()`, `validate()` for build-time checking |
| `LifecycleStateEnteredData`, `LifecycleStateExitedData` | CloudEvent data records for lifecycle state transitions. `tenancyId`, `nodeId`, `nodeType`, `state`, `previousState`/`nextState`, `customEventType` |
| `NodeStepExecutor` | Per-node execution logic extracted from SimpleTransitionExecutor — human gating, approval lifecycle, OTel spans. `execute(DesiredNode, StepAction, DesiredStateGraph, String tenancyId) → StepOutcome` |
| `ParallelTransitionExecutor` | Layer-based concurrent provisioning via virtual threads. Per-NodeType `Semaphore` rate limiting from `NodeProvisioner.maxConcurrency()`. Failure propagation to dependents across layers. Activated via `PARALLEL_EXECUTION` BooleanPreference |
| `StatefulNodeProvisioner` | Decorator wrapping `NodeProvisioner` with per-node `OrcStateMachine<NodeLifecycleState>` (from yaml-core). Validates lifecycle transitions via CAS, fires `TransitionAction` items from `NodeLifecycleDefinition.onEnter`/`onExit` with try-catch-log guards. `initializeNodeState()` for state reconstruction from actual state |
| `TransitionActionHandler` | `@FunctionalInterface` — `execute(TransitionAction, NodeId, NodeLifecycleState, String tenancyId)`. CDI: `CdiTransitionActionHandler` dispatches to `ReconciliationEventEmitter` + `Event<CloudEvent>` |
| `StatefulNodeProvisionerRouter` | `@ApplicationScoped` — wraps provisioners with matching `NodeLifecycleDefinition` beans in `StatefulNodeProvisioner` decorators. Validates lifecycle definitions at construction. Displaces `CdiNodeProvisionerRouter` (`@DefaultBean`) |

## Ordering Rule — Pruning Before Growing

1. Diff desired graph vs actual state
2. Plan removal workflows (leaves before roots — dependency-aware)
3. Plan addition workflows (roots before leaves — dependency-aware)
4. Execute via TransitionExecutor SPI (simple sequential or case-backed Worker(Workflow) phases)

This ensures no dangling dependencies and no half-removed states.

## Human Nodes

`DesiredNode.humanGating` controls per-action routing via `HumanGating` enum (NONE, PROVISION_ONLY,
DEPROVISION_ONLY, ALL). `SimpleTransitionExecutor` checks `node.requiresHuman(StepAction)` independently
for each action — a node with `PROVISION_ONLY` routes provision to `HumanNodeHandler` and deprovision
to the provisioner. Precedence per action: humanGating > PendingApproval > provisioner.

`NodeSpec.humanGating()` provides type-level gating (default NONE). `DesiredNode.humanGating` provides
instance-level gating. Merge: per-action OR — either source can elevate an action to human-gated.

`NoOpHumanNodeHandler` (`@DefaultBean`) skips the node for both actions (misconfiguration signal).
Human nodes that need lifecycle management require `CaseTransitionExecutor` (casehub-engine-desiredstate) — it
creates `HumanTaskTarget` case bindings (binding names: `human-provision-<nodeId>`,
`human-deprovision-<nodeId>`), delegating human task execution to casehub-work. CTE cancels any
previous active case before starting a new one, cascading cancellation to associated WorkItems.

`WorkItemHumanNodeHandler` was removed (#72) — creating orphaned WorkItems without case lifecycle
is not a valid deployment option.

**Approval-gated nodes:** `NodeProvisioner.provision()` may return `PendingApproval(nodeId, planReference)` →
`SimpleTransitionExecutor` delegates to `PendingApprovalHandler` SPI. `NoOpPendingApprovalHandler` (`@DefaultBean`)
returns Failed (misconfiguration signal). `WorkItemPendingApprovalHandler` (work-adapter, classpath-activated)
creates a WorkItem and polls each cycle; on approval, re-calls the provisioner with
`PlanApproval` in `ProvisionContext`. On rejection, fires `FaultType.APPROVAL_REJECTED` via `StepOutcome.Rejected`.
Same pattern applies to deprovision via `DeprovisionContext`.

## Cross-Repo Conventions

Protocols live in `casehub/garden`. Do not write protocol files in this repo.

## Artifact Locations

| Skill | Writes to |
|-------|-----------|
| brainstorming (specs) | `docs/specs/` |
| adr | `docs/adr/` |
| handover | workspace `HANDOFF.md` |
| write-blog | project `docs/blog/` |

## Work Tracking

**Issue tracking:** enabled
**GitHub repo:** casehubio/casehub-desiredstate

## Workspace

**Project repo:** `proj/`
**Workspace state:** `.notes/` (notes store)
**Workspace type:** public
