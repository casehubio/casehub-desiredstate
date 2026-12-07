package io.casehub.desiredstate.goal.adapter;

import io.casehub.desiredstate.api.CompilationResult;
import io.casehub.desiredstate.api.Dependency;
import io.casehub.desiredstate.api.DesiredNode;
import io.casehub.desiredstate.api.DesiredStateGraph;
import io.casehub.desiredstate.api.DesiredStateGraphFactory;
import io.casehub.desiredstate.api.HumanGating;
import io.casehub.desiredstate.api.NodeId;
import io.casehub.desiredstate.goal.GoalDefinition;
import io.casehub.desiredstate.goal.GoalRequirement;
import io.casehub.desiredstate.goal.InMemoryGoalRegistry;
import io.casehub.desiredstate.goal.InMemoryGoalResolutionStore;
import io.casehub.desiredstate.goal.Resolution;
import io.casehub.desiredstate.goal.ResolvedGoal;
import io.casehub.desiredstate.goal.ResolvedGoalGraph;
import io.casehub.desiredstate.goal.resolver.GoalResolver;
import io.casehub.desiredstate.runtime.DefaultDesiredStateGraphFactory;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class GoalGraphCompilerTest {

    private final GoalGraphCompiler compiler = new GoalGraphCompiler();
    private final GoalResolver planner = new GoalResolver();
    private final DesiredStateGraphFactory factory = new DefaultDesiredStateGraphFactory();

    @Test
    void compilesResolvedGoalsIntoDesiredStateGraph() {
        var registry = new InMemoryGoalRegistry();
        registry.register(GoalDefinition.builder("install-db").build());
        registry.register(GoalDefinition.builder("start-app")
                .requires(List.of(GoalRequirement.named("install-db")))
                .build());

        ResolvedGoalGraph resolved = planner.plan("start-app", registry, goal -> false);
        CompilationResult result = compiler.compile(resolved, factory);

        assertThat(result).isInstanceOf(CompilationResult.SingleGraph.class);
        DesiredStateGraph graph = ((CompilationResult.SingleGraph) result).graph();

        assertThat(graph.nodes()).hasSize(2);
        assertThat(graph.nodes()).containsKey(NodeId.of("install-db"));
        assertThat(graph.nodes()).containsKey(NodeId.of("start-app"));

        assertThat(graph.dependencies()).contains(
                new Dependency(NodeId.of("start-app"), NodeId.of("install-db")));
    }

    @Test
    void skipsSatisfiedGoals() {
        var registry = new InMemoryGoalRegistry();
        registry.register(GoalDefinition.builder("already-done").build());
        registry.register(GoalDefinition.builder("needs-work")
                .requires(List.of(GoalRequirement.named("already-done")))
                .build());

        ResolvedGoalGraph resolved = planner.plan("needs-work", registry,
                goal -> goal.name().equals("already-done"));
        CompilationResult result = compiler.compile(resolved, factory);

        DesiredStateGraph graph = ((CompilationResult.SingleGraph) result).graph();
        assertThat(graph.nodes()).hasSize(1);
        assertThat(graph.nodes()).containsKey(NodeId.of("needs-work"));
    }

    @Test
    void emptyGraphWhenAllSatisfied() {
        var registry = new InMemoryGoalRegistry();
        registry.register(GoalDefinition.builder("done").build());

        ResolvedGoalGraph resolved = planner.plan("done", registry, goal -> true);
        CompilationResult result = compiler.compile(resolved, factory);

        DesiredStateGraph graph = ((CompilationResult.SingleGraph) result).graph();
        assertThat(graph.isEmpty()).isTrue();
    }

    @Test
    void nodesHaveGoalNodeType() {
        var registry = new InMemoryGoalRegistry();
        registry.register(GoalDefinition.builder("typed").build());

        ResolvedGoalGraph resolved = planner.plan("typed", registry, goal -> false);
        CompilationResult result = compiler.compile(resolved, factory);

        DesiredStateGraph graph = ((CompilationResult.SingleGraph) result).graph();
        DesiredNode node = graph.nodes().get(NodeId.of("typed"));
        assertThat(node.type()).isEqualTo(GoalNodeSpec.GOAL_NODE_TYPE);
        assertThat(node.spec()).isInstanceOf(GoalNodeSpec.class);
        assertThat(((GoalNodeSpec) node.spec()).goal().name()).isEqualTo("typed");
    }

    @Test
    void threeGoalChainProducesCorrectDependencies() {
        var registry = new InMemoryGoalRegistry();
        registry.register(GoalDefinition.builder("c")
                .requires(List.of(GoalRequirement.named("b")))
                .build());
        registry.register(GoalDefinition.builder("b")
                .requires(List.of(GoalRequirement.named("a")))
                .build());
        registry.register(GoalDefinition.builder("a").build());

        ResolvedGoalGraph resolved = planner.plan("c", registry, goal -> false);
        CompilationResult result = compiler.compile(resolved, factory);

        DesiredStateGraph graph = ((CompilationResult.SingleGraph) result).graph();
        assertThat(graph.nodes()).hasSize(3);

        assertThat(graph.dependenciesOf(NodeId.of("c"))).contains(NodeId.of("b"));
        assertThat(graph.dependenciesOf(NodeId.of("b"))).contains(NodeId.of("a"));
        assertThat(graph.roots()).contains(NodeId.of("a"));
    }


    @Test
    void approvalRequiredPropagatedToDesiredNode() {
        var registry = new InMemoryGoalRegistry();
        registry.register(GoalDefinition.builder("gated-goal")
                                        .humanGating(HumanGating.PROVISION_ONLY)
                                        .build());

        ResolvedGoalGraph resolved = planner.plan("gated-goal", registry, goal -> false);
        CompilationResult result   = compiler.compile(resolved, factory);

        DesiredStateGraph graph = ((CompilationResult.SingleGraph) result).graph();
        DesiredNode       node  = graph.nodes().get(NodeId.of("gated-goal"));
        assertThat(node.humanGating()).isEqualTo(HumanGating.PROVISION_ONLY);
    }

    @Test
    void noHumanGatingDefaultsToNone() {
        var registry = new InMemoryGoalRegistry();
        registry.register(GoalDefinition.builder("ungated").build());

        ResolvedGoalGraph resolved = planner.plan("ungated", registry, goal -> false);
        CompilationResult result   = compiler.compile(resolved, factory);

        DesiredStateGraph graph = ((CompilationResult.SingleGraph) result).graph();
        DesiredNode       node  = graph.nodes().get(NodeId.of("ungated"));
        assertThat(node.humanGating()).isEqualTo(HumanGating.NONE);
    }

    @Test
    void compile_embedsResolvedOutputsFromStore() {
        var store = new InMemoryGoalResolutionStore();
        store.store("goal-a", Resolution.of("provider-x", Map.of("endpoint", "http://example.com")));
        var compilerWithStore = new GoalGraphCompiler(store);

        GoalDefinition def = GoalDefinition.builder("goal-a").build();
        ResolvedGoalGraph graph = new ResolvedGoalGraph(
                List.of(new ResolvedGoal(def, false)), List.of());

        CompilationResult result = compilerWithStore.compile(graph, factory);
        DesiredStateGraph dsGraph = ((CompilationResult.SingleGraph) result).graph();
        DesiredNode node = dsGraph.nodes().get(NodeId.of("goal-a"));
        GoalNodeSpec spec = (GoalNodeSpec) node.spec();

        assertThat(spec.resolvedOutputs()).containsEntry("endpoint", "http://example.com");
    }

    @Test
    void compile_emptyOutputsWhenNoResolution() {
        var compilerWithStore = new GoalGraphCompiler(new InMemoryGoalResolutionStore());

        GoalDefinition def = GoalDefinition.builder("goal-a").build();
        ResolvedGoalGraph graph = new ResolvedGoalGraph(
                List.of(new ResolvedGoal(def, false)), List.of());

        CompilationResult result = compilerWithStore.compile(graph, factory);
        DesiredStateGraph dsGraph = ((CompilationResult.SingleGraph) result).graph();
        DesiredNode node = dsGraph.nodes().get(NodeId.of("goal-a"));
        GoalNodeSpec spec = (GoalNodeSpec) node.spec();

        assertThat(spec.resolvedOutputs()).isEmpty();
    }

    @Test
    void compile_emptyOutputsWhenNoStore() {
        GoalDefinition def = GoalDefinition.builder("goal-a").build();
        ResolvedGoalGraph graph = new ResolvedGoalGraph(
                List.of(new ResolvedGoal(def, false)), List.of());

        CompilationResult result = compiler.compile(graph, factory);
        DesiredStateGraph dsGraph = ((CompilationResult.SingleGraph) result).graph();
        DesiredNode node = dsGraph.nodes().get(NodeId.of("goal-a"));
        GoalNodeSpec spec = (GoalNodeSpec) node.spec();

        assertThat(spec.resolvedOutputs()).isEmpty();
    }

}
