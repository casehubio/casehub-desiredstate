package io.casehub.desiredstate.goal.probe;

import io.casehub.desiredstate.goal.ConditionProbe;
import io.casehub.desiredstate.goal.GoalDefinition;
import io.casehub.yaml.plugin.api.Action;
import io.casehub.yaml.plugin.api.Definition;
import io.casehub.yaml.plugin.api.MapServiceRegistry;
import io.casehub.yaml.plugin.api.PluginRegistry;
import io.casehub.yaml.plugin.api.Result;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import static org.assertj.core.api.Assertions.assertThat;

class ConditionProbeEvaluatorTest {

    private final TestPluginRegistry registry = new TestPluginRegistry();
    private final MapServiceRegistry services = new MapServiceRegistry();
    private ConditionProbeEvaluator evaluator;

    @BeforeEach
    void setUp() {
        registry.register(Definition.of("file-check")
                .description("Checks file exists")
                .execute((params, svc) -> {
                    String path = (String) params.get("path");
                    if (path != null && Files.exists(Path.of(path))) {
                        return Result.of(Map.of("satisfied", true));
                    }
                    return Result.failed("File not found: " + path);
                })
                .build());

        registry.register(Definition.of("always-true")
                .description("Always succeeds")
                .execute((params, svc) -> Result.of(Map.of("satisfied", true)))
                .build());

        registry.register(Definition.of("always-false")
                .description("Always fails")
                .execute((params, svc) -> Result.failed("Not satisfied"))
                .build());

        registry.register(Definition.of("throws")
                .description("Throws exception")
                .execute((params, svc) -> { throw new RuntimeException("boom"); })
                .build());

        registry.register(Definition.of("port-check")
                .description("Checks that a TCP port is listening")
                .execute((params, svc) -> {
                    int port = ((Number) params.get("port")).intValue();
                    String host = params.containsKey("host") ? (String) params.get("host") : "localhost";
                    int timeoutMs = params.containsKey("timeoutMs") ? ((Number) params.get("timeoutMs")).intValue() : 2000;
                    try (Socket socket = new Socket()) {
                        socket.connect(new InetSocketAddress(host, port), timeoutMs);
                        return Result.of(Map.of("satisfied", true));
                    } catch (Exception e) {
                        return Result.failed("Port " + port + " on " + host + " is not listening");
                    }
                })
                .build());

        evaluator = new ConditionProbeEvaluator(registry, services);
    }

    @Test
    void satisfiedWhenAllProbesPass() {
        GoalDefinition goal = GoalDefinition.builder("test")
                .satisfiedWhen(List.of(
                        ConditionProbe.of("always-true"),
                        ConditionProbe.of("always-true")))
                .build();

        assertThat(evaluator.isSatisfied(goal)).isTrue();
    }

    @Test
    void notSatisfiedWhenAnyProbeFails() {
        GoalDefinition goal = GoalDefinition.builder("test")
                .satisfiedWhen(List.of(
                        ConditionProbe.of("always-true"),
                        ConditionProbe.of("always-false")))
                .build();

        assertThat(evaluator.isSatisfied(goal)).isFalse();
    }

    @Test
    void notSatisfiedWhenNoProbes() {
        GoalDefinition goal = GoalDefinition.builder("test").build();

        assertThat(evaluator.isSatisfied(goal)).isFalse();
    }

    @Test
    void notSatisfiedWhenProbeThrows() {
        GoalDefinition goal = GoalDefinition.builder("test")
                .satisfiedWhen(List.of(ConditionProbe.of("throws")))
                .build();

        assertThat(evaluator.isSatisfied(goal)).isFalse();
    }

    @Test
    void notSatisfiedWhenProbeTypeUnknown() {
        GoalDefinition goal = GoalDefinition.builder("test")
                .satisfiedWhen(List.of(ConditionProbe.of("nonexistent-check")))
                .build();

        assertThat(evaluator.isSatisfied(goal)).isFalse();
    }

    @Test
    void fileCheckProbeWithRealFile(@TempDir Path tempDir) throws IOException {
        Path existing = Files.createFile(tempDir.resolve("marker.txt"));

        GoalDefinition satisfied = GoalDefinition.builder("has-file")
                .satisfiedWhen(List.of(ConditionProbe.of("file-check",
                        Map.of("path", existing.toString()))))
                .build();

        GoalDefinition unsatisfied = GoalDefinition.builder("missing-file")
                .satisfiedWhen(List.of(ConditionProbe.of("file-check",
                        Map.of("path", tempDir.resolve("does-not-exist.txt").toString()))))
                .build();

        assertThat(evaluator.isSatisfied(satisfied)).isTrue();
        assertThat(evaluator.isSatisfied(unsatisfied)).isFalse();
    }

    @Test
    void portCheckProbeWithRealListener() throws IOException {
        int port;
        try (ServerSocket server = new ServerSocket(0)) {
            port = server.getLocalPort();

            GoalDefinition satisfied = GoalDefinition.builder("port-open")
                    .satisfiedWhen(List.of(ConditionProbe.of("port-check",
                            Map.of("port", port, "host", "localhost"))))
                    .build();

            assertThat(evaluator.isSatisfied(satisfied)).isTrue();
        }

        GoalDefinition unsatisfied = GoalDefinition.builder("port-closed")
                .satisfiedWhen(List.of(ConditionProbe.of("port-check",
                        Map.of("port", port, "host", "localhost"))))
                .build();

        assertThat(evaluator.isSatisfied(unsatisfied)).isFalse();
    }

    @Test
    void passesParamsToProbe() {
        registry.register(Definition.of("param-check")
                .description("Checks specific param")
                .execute((params, svc) -> {
                    if ("expected".equals(params.get("key"))) {
                        return Result.of(Map.of("satisfied", true));
                    }
                    return Result.failed("Wrong param");
                })
                .build());

        GoalDefinition goal = GoalDefinition.builder("test")
                .satisfiedWhen(List.of(ConditionProbe.of("param-check",
                        Map.of("key", "expected"))))
                .build();

        assertThat(evaluator.isSatisfied(goal)).isTrue();
    }

    private static class TestPluginRegistry implements PluginRegistry {
        private final ConcurrentHashMap<String, Definition> defs = new ConcurrentHashMap<>();

        @Override
        public void register(Definition definition) {
            defs.put(definition.name(), definition);
        }

        @Override
        public Optional<Definition> unregister(String actionName) {
            return Optional.ofNullable(defs.remove(actionName));
        }

        @Override
        public Optional<Definition> resolve(String actionName) {
            return Optional.ofNullable(defs.get(actionName));
        }

        @Override
        public Set<String> availableActions() {
            return Set.copyOf(defs.keySet());
        }
    }
}
