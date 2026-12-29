package io.casehub.desiredstate.example.pipeline;

import io.casehub.platform.agent.AgentEvent;
import io.casehub.platform.agent.AgentProvider;
import io.casehub.platform.agent.AgentSession;
import io.casehub.platform.agent.AgentSessionConfig;
import io.casehub.platform.agent.AgentSessionInit;
import io.smallrye.mutiny.Multi;
import io.smallrye.mutiny.Uni;

import java.time.Duration;

class NoOpAgentProvider implements AgentProvider {

    @Override
    public Multi<AgentEvent> invoke(AgentSessionConfig config) {
        return Multi.createFrom().empty();
    }

    @Override
    public AgentSession openSession(AgentSessionInit init) {
        return new AgentSession() {
            @Override public Multi<AgentEvent> query(String prompt) { return Multi.createFrom().empty(); }
            @Override public Uni<Void> interrupt() { return Uni.createFrom().voidItem(); }
            @Override public void close(Duration maxWait) {}
        };
    }
}
