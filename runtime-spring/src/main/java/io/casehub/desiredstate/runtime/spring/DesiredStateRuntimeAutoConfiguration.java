package io.casehub.desiredstate.runtime.spring;

import io.casehub.desiredstate.api.ActualStateAdapterRouter;
import io.casehub.desiredstate.api.ConfigurationAdapter;
import io.casehub.desiredstate.api.ConfigurationRetriever;
import io.casehub.desiredstate.api.DesiredStateGraphFactory;
import io.casehub.desiredstate.api.DriftPolicy;
import io.casehub.desiredstate.api.DriftPolicyEvaluator;
import io.casehub.desiredstate.api.ExemptionStore;
import io.casehub.desiredstate.api.FaultCountStore;
import io.casehub.desiredstate.api.FaultPolicy;
import io.casehub.desiredstate.api.FaultPolicyEvaluator;
import io.casehub.desiredstate.api.GlobalReconciliationListener;
import io.casehub.desiredstate.api.HumanNodeHandler;
import io.casehub.desiredstate.api.InMemoryExemptionStore;
import io.casehub.desiredstate.api.LifecycleStepExecutor;
import io.casehub.desiredstate.api.MergedEventSource;
import io.casehub.desiredstate.api.NodeProvisionerRouter;
import io.casehub.desiredstate.api.PendingApprovalHandler;
import io.casehub.desiredstate.api.ReconciliationCompletedData;
import io.casehub.desiredstate.api.ReconciliationStateStore;
import io.casehub.desiredstate.api.SituationRecompiler;
import io.casehub.desiredstate.api.TransitionExecutor;
import io.casehub.desiredstate.runtime.CbrFaultPolicy;
import io.casehub.desiredstate.runtime.CbrProposalTracker;
import io.casehub.desiredstate.runtime.CbrSituationRecompiler;
import io.casehub.desiredstate.runtime.DefaultDesiredStateGraphFactory;
import io.casehub.desiredstate.runtime.DefaultDiscoveryAdapterRouter;
import io.casehub.desiredstate.runtime.DefaultFaultCountStore;
import io.casehub.desiredstate.runtime.DefaultReconciliationStateStore;
import io.casehub.desiredstate.runtime.DesiredStatePreferenceKeys;
import io.casehub.desiredstate.runtime.DiscoveryOrchestrator;
import io.casehub.desiredstate.runtime.DriftPolicyEngine;
import io.casehub.desiredstate.runtime.ExemptionEvictionListener;
import io.casehub.desiredstate.runtime.FaultCountEvictionListener;
import io.casehub.desiredstate.runtime.FaultPolicyEngine;
import io.casehub.desiredstate.runtime.NodeStepExecutor;
import io.casehub.desiredstate.runtime.ReconciliationLoop;
import io.casehub.desiredstate.runtime.SimpleTransitionExecutor;
import io.casehub.desiredstate.runtime.SituationRecompilerEngine;
import io.casehub.desiredstate.runtime.TransitionPlanner;
import io.casehub.platform.api.preferences.PreferenceProvider;
import io.cloudevents.CloudEvent;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Bean;

import java.util.List;
import java.util.function.Consumer;

@AutoConfiguration
@ConditionalOnClass(ReconciliationLoop.class)
public class DesiredStateRuntimeAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public TransitionPlanner transitionPlanner() {
        return new TransitionPlanner();
    }

    @Bean
    @ConditionalOnMissingBean
    public FaultPolicyEvaluator faultPolicyEngine(List<FaultPolicy> policies) {
        return new FaultPolicyEngine(policies);
    }

    @Bean
    @ConditionalOnMissingBean
    public SituationRecompilerEngine situationRecompilerEngine(
            List<SituationRecompiler> recompilers,
            io.casehub.platform.api.preferences.PreferenceProvider preferenceProvider) {
        io.casehub.platform.api.preferences.Preferences prefs = preferenceProvider.resolve(
                io.casehub.platform.api.preferences.SettingsScope.root(
                        io.casehub.platform.api.identity.TenancyConstants.PLATFORM_TENANT_ID));
        io.casehub.platform.api.preferences.DurationPreference pref =
                prefs.getOrDefault(DesiredStatePreferenceKeys.STABILIZATION_WINDOW, DesiredStatePreferenceKeys.GLOBAL_SUB_KEY);
        java.time.Duration window = pref.duration();
        java.util.concurrent.ScheduledExecutorService scheduler = window.isZero()
                                                                  ? null
                                                                  : java.util.concurrent.Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "stabilization-drain");
            t.setDaemon(true);
            return t;
        });
        return new SituationRecompilerEngine(recompilers, window, scheduler, null);
    }

    @Bean
    @ConditionalOnMissingBean
    public CbrProposalTracker cbrProposalTracker() {
        return new CbrProposalTracker();
    }

    @Bean
    @ConditionalOnMissingBean
    public CbrFaultPolicy cbrFaultPolicy(
            ConfigurationRetriever retriever,
            ConfigurationAdapter adapter,
            PreferenceProvider preferenceProvider,
            CbrProposalTracker tracker) {
        return new CbrFaultPolicy(retriever, adapter, preferenceProvider, tracker);
    }

    @Bean
    @ConditionalOnMissingBean
    public CbrSituationRecompiler cbrSituationRecompiler(
            ConfigurationRetriever retriever,
            ConfigurationAdapter adapter,
            PreferenceProvider preferenceProvider,
            CbrProposalTracker tracker) {
        return new CbrSituationRecompiler(retriever, adapter, preferenceProvider, tracker);
    }

    @Bean
    @ConditionalOnMissingBean
    public FaultCountEvictionListener faultCountEvictionListener(
            FaultCountStore store) {
        return new FaultCountEvictionListener(store);
    }

    @Bean
    @ConditionalOnMissingBean
    public DriftPolicyEvaluator driftPolicyEngine(List<DriftPolicy> policies) {
        policies.sort(org.springframework.core.annotation.AnnotationAwareOrderComparator.INSTANCE);
        return new DriftPolicyEngine(policies);
    }

    @Bean
    @ConditionalOnMissingBean(ExemptionStore.class)
    public ExemptionStore exemptionStore() {
        return new InMemoryExemptionStore();
    }

    @Bean
    @ConditionalOnMissingBean
    public ExemptionEvictionListener exemptionEvictionListener(ExemptionStore store) {
        return new ExemptionEvictionListener(store);
    }

    @Bean
    @ConditionalOnMissingBean
    public NodeStepExecutor nodeStepExecutor(
            NodeProvisionerRouter router,
            HumanNodeHandler humanNodeHandler,
            PendingApprovalHandler pendingApprovalHandler,
            LifecycleStepExecutor lifecycleStepExecutor) {
        return new NodeStepExecutor(router, humanNodeHandler,
                                    pendingApprovalHandler, lifecycleStepExecutor);
    }

    @Bean
    @ConditionalOnMissingBean(TransitionExecutor.class)
    public TransitionExecutor transitionExecutor(NodeStepExecutor nodeStepExecutor,
                                                 NodeProvisionerRouter router,
                                                 PreferenceProvider preferenceProvider) {
        io.casehub.platform.api.preferences.Preferences prefs = preferenceProvider.resolve(
                io.casehub.platform.api.preferences.SettingsScope.root(
                        io.casehub.platform.api.identity.TenancyConstants.PLATFORM_TENANT_ID));
        io.casehub.platform.api.preferences.BooleanPreference parallel =
                prefs.get(io.casehub.desiredstate.runtime.DesiredStatePreferenceKeys.PARALLEL_EXECUTION);
        if (parallel != null && parallel.value()) {
            return new io.casehub.desiredstate.runtime.ParallelTransitionExecutor(
                    nodeStepExecutor, router, java.time.Duration.ofMinutes(5));
        }
        return new SimpleTransitionExecutor(nodeStepExecutor);
    }


    @Bean
    @ConditionalOnMissingBean(io.casehub.desiredstate.api.PlanApprovalPolicy.class)
    public io.casehub.desiredstate.api.PlanApprovalPolicy planApprovalPolicy() {
        return new io.casehub.desiredstate.runtime.NoOpPlanApprovalPolicy();
    }

    @Bean
    @ConditionalOnMissingBean(io.casehub.desiredstate.api.PlanApprovalHandler.class)
    public io.casehub.desiredstate.api.PlanApprovalHandler planApprovalHandler() {
        return new io.casehub.desiredstate.runtime.NoOpPlanApprovalHandler();
    }

    @Bean
    @ConditionalOnMissingBean
    public io.casehub.desiredstate.runtime.PlanApprovalGate planApprovalGate(
            io.casehub.desiredstate.api.PlanApprovalPolicy policy,
            io.casehub.desiredstate.api.PlanApprovalHandler handler) {
        return new io.casehub.desiredstate.runtime.PlanApprovalGate(policy, handler);
    }

    @Bean
    @ConditionalOnMissingBean
    public ReconciliationLoop reconciliationLoop(
            TransitionPlanner planner,
            TransitionExecutor executor,
            ActualStateAdapterRouter actualStateRouter,
            FaultPolicyEvaluator faultPolicyEngine,
            MergedEventSource mergedEventSource,
            NodeProvisionerRouter router,
            ApplicationEventPublisher eventPublisher,
            List<GlobalReconciliationListener> listeners,
            CbrProposalTracker cbrTracker,
            ReconciliationStateStore stateStore,
            DriftPolicyEvaluator driftPolicyEngine,
            ExemptionStore exemptionStore,
            io.casehub.desiredstate.runtime.PlanApprovalGate approvalGate,
            io.casehub.desiredstate.api.DesiredStateHistoryStore historyStore,
            io.casehub.platform.api.preferences.PreferenceProvider preferenceProvider,
            io.casehub.desiredstate.api.RollbackCheckpointStore rollbackCheckpointStore) {
        Consumer<CloudEvent> cloudEventSink = event -> eventPublisher.publishEvent(event);
        return new ReconciliationLoop(planner, executor, actualStateRouter,
                                      faultPolicyEngine, mergedEventSource, router,
                                      ReconciliationLoop.DEFAULT_DEBOUNCE, null,
                                      cloudEventSink, cbrTracker, listeners, stateStore,
                                      ReconciliationCompletedData.NODE_OUTCOMES_THRESHOLD,
                                      driftPolicyEngine, exemptionStore, approvalGate,
                                      historyStore, null, preferenceProvider, null,
                                      rollbackCheckpointStore);
    }

    @Bean
    @ConditionalOnMissingBean(FaultCountStore.class)
    public DefaultFaultCountStore defaultFaultCountStore() {
        return new DefaultFaultCountStore();
    }

    @Bean
    @ConditionalOnMissingBean(ReconciliationStateStore.class)
    public DefaultReconciliationStateStore defaultReconciliationStateStore() {
        return new DefaultReconciliationStateStore();
    }

    @Bean
    @ConditionalOnMissingBean(io.casehub.desiredstate.api.RollbackCheckpointStore.class)
    public io.casehub.desiredstate.runtime.DefaultRollbackCheckpointStore defaultRollbackCheckpointStore() {
        return new io.casehub.desiredstate.runtime.DefaultRollbackCheckpointStore();
    }

    @Bean
    @ConditionalOnMissingBean(io.casehub.desiredstate.api.DesiredStateHistoryStore.class)
    public io.casehub.desiredstate.runtime.DefaultDesiredStateHistoryStore defaultDesiredStateHistoryStore() {
        return new io.casehub.desiredstate.runtime.DefaultDesiredStateHistoryStore();
    }


    @Bean
    @ConditionalOnMissingBean(DesiredStateGraphFactory.class)
    public DefaultDesiredStateGraphFactory defaultDesiredStateGraphFactory() {
        return new DefaultDesiredStateGraphFactory();
    }

    @Bean
    @ConditionalOnMissingBean
    public io.casehub.desiredstate.runtime.ReconciliationEventEmitter reconciliationEventEmitter() {
        return new io.casehub.desiredstate.runtime.ReconciliationEventEmitter();
    }

    @Bean
    @ConditionalOnMissingBean(MergedEventSource.class)
    public MergedEventSource mergedEventSource(List<io.casehub.desiredstate.api.EventSource> sources) {
        return new io.casehub.desiredstate.runtime.DefaultMergedEventSource(sources);
    }

    @Bean
    @ConditionalOnMissingBean(ActualStateAdapterRouter.class)
    public ActualStateAdapterRouter actualStateAdapterRouter(
            List<io.casehub.desiredstate.api.ActualStateAdapter> adapters) {
        return new io.casehub.desiredstate.runtime.DefaultActualStateAdapterRouter(adapters);
    }

    @Bean
    @ConditionalOnMissingBean(HumanNodeHandler.class)
    public HumanNodeHandler humanNodeHandler() {
        return new io.casehub.desiredstate.runtime.NoOpHumanNodeHandler();
    }

    @Bean
    @ConditionalOnMissingBean(PendingApprovalHandler.class)
    public PendingApprovalHandler pendingApprovalHandler() {
        return new io.casehub.desiredstate.runtime.NoOpPendingApprovalHandler();
    }

    @Bean
    @ConditionalOnMissingBean(io.casehub.desiredstate.api.NotificationSink.class)
    public io.casehub.desiredstate.api.NotificationSink notificationSink() {
        return new io.casehub.desiredstate.runtime.LoggingNotificationSink();
    }

    @Bean
    @ConditionalOnMissingBean(LifecycleStepExecutor.class)
    public LifecycleStepExecutor lifecycleStepExecutor(
            io.casehub.desiredstate.api.NotificationSink notificationSink) {
        return new io.casehub.desiredstate.runtime.DefaultLifecycleStepExecutor(notificationSink);
    }

    @Bean
    @ConditionalOnMissingBean(io.casehub.desiredstate.api.ConfigurationRetriever.class)
    public io.casehub.desiredstate.api.ConfigurationRetriever configurationRetriever() {
        return new io.casehub.desiredstate.runtime.NoOpConfigurationRetriever();
    }

    @Bean
    @ConditionalOnMissingBean(io.casehub.desiredstate.api.ConfigurationAdapter.class)
    public io.casehub.desiredstate.api.ConfigurationAdapter configurationAdapter() {
        return new io.casehub.desiredstate.runtime.NoOpConfigurationAdapter();
    }

    @Bean
    @ConditionalOnMissingBean
    public io.casehub.desiredstate.runtime.LifecycleManager lifecycleManager(
            io.casehub.desiredstate.runtime.ReconciliationLoop reconciliationLoop) {
        return new io.casehub.desiredstate.runtime.LifecycleManager(reconciliationLoop);
    }

    @Bean
    @ConditionalOnMissingBean
    public io.casehub.desiredstate.runtime.SituationRecompilerDispatchCore situationRecompilerDispatchCore(
            io.casehub.desiredstate.runtime.SituationRecompilerEngine engine,
            io.casehub.desiredstate.runtime.LifecycleManager lifecycleManager,
            io.casehub.desiredstate.runtime.ReconciliationLoop reconciliationLoop,
            ActualStateAdapterRouter actualStateRouter,
            io.casehub.desiredstate.api.DesiredStateGraphFactory graphFactory,
            io.casehub.ras.api.SituationSource situationSource,
            org.springframework.beans.factory.ObjectProvider<io.casehub.desiredstate.runtime.composition.CrossDomainCompositionEngine> compositionEngineProvider) {
        var core = new io.casehub.desiredstate.runtime.SituationRecompilerDispatchCore(
                engine, lifecycleManager, reconciliationLoop,
                actualStateRouter, graphFactory, situationSource,
                compositionEngineProvider.getIfAvailable());
        engine.setDrainHandler(core::handleDrain);
        return core;
    }

    @Bean
    @ConditionalOnMissingBean(io.casehub.ras.api.SituationSource.class)
    public io.casehub.ras.api.SituationSource situationSource() {
        return new io.casehub.desiredstate.runtime.NoOpSituationSource();
    }

    @Bean
    @ConditionalOnMissingBean
    public SpringSituationRecompilerDispatch springSituationRecompilerDispatch(
            io.casehub.desiredstate.runtime.SituationRecompilerDispatchCore core) {
        return new SpringSituationRecompilerDispatch(core);
    }


    @Bean
    @ConditionalOnMissingBean(io.casehub.desiredstate.runtime.TransitionActionHandler.class)
    public io.casehub.desiredstate.runtime.TransitionActionHandler transitionActionHandler(
            io.casehub.desiredstate.runtime.ReconciliationEventEmitter emitter,
            ApplicationEventPublisher eventPublisher) {
        return (action, nodeId, state, tenancyId) -> {
            if (action instanceof io.casehub.desiredstate.api.TransitionAction.EmitEvent emit) {
                var data = new io.casehub.desiredstate.api.LifecycleStateEnteredData(
                        tenancyId, nodeId.value(), null, state.name(), null, emit.eventType());
                CloudEvent event = emitter.lifecycleStateEntered(data);
                eventPublisher.publishEvent(event);
            }
        };
    }

    @Bean
    @ConditionalOnMissingBean(NodeProvisionerRouter.class)
    public io.casehub.desiredstate.runtime.DefaultNodeProvisionerRouter nodeProvisionerRouter(
            List<io.casehub.desiredstate.api.NodeProvisioner> provisioners,
            List<io.casehub.desiredstate.api.NodeLifecycleDefinition> lifecycles,
            io.casehub.desiredstate.runtime.TransitionActionHandler actionHandler,
            io.casehub.platform.api.preferences.PreferenceProvider preferenceProvider) {
        java.util.Map<io.casehub.desiredstate.api.NodeType, io.casehub.desiredstate.api.NodeLifecycleDefinition> lifecycleMap = new java.util.HashMap<>();
        for (var lifecycle : lifecycles) {
            lifecycleMap.put(lifecycle.nodeType(), lifecycle);
        }
        java.util.List<io.casehub.desiredstate.api.NodeProvisioner> wrapped = new java.util.ArrayList<>(provisioners.size());
        for (var prov : provisioners) {
            io.casehub.desiredstate.api.NodeLifecycleDefinition matched = null;
            for (var type : prov.handledTypes()) {
                matched = lifecycleMap.get(type);
                if (matched != null) {break;}
            }
            if (matched != null) {
                wrapped.add(new io.casehub.desiredstate.runtime.StatefulNodeProvisioner(prov, matched, actionHandler));
            } else {
                wrapped.add(prov);
            }
        }
        return new io.casehub.desiredstate.runtime.DefaultNodeProvisionerRouter(wrapped, preferenceProvider);
    }


    @Bean
    @ConditionalOnMissingBean
    public DefaultDiscoveryAdapterRouter discoveryAdapterRouter(
            List<io.casehub.desiredstate.api.DiscoveryAdapter> adapters) {
        return new DefaultDiscoveryAdapterRouter(adapters);
    }

    @Bean
    @ConditionalOnMissingBean
    public DiscoveryOrchestrator discoveryOrchestrator(
            DefaultDiscoveryAdapterRouter router,
            DesiredStateGraphFactory graphFactory,
            io.casehub.desiredstate.api.ReconciliationStateStore stateStore) {
        return new DiscoveryOrchestrator(router, graphFactory, stateStore);
    }
}
