package io.casehub.desiredstate.example.pipeline;

import io.casehub.platform.agent.AgentEvent;
import io.casehub.platform.agent.AgentProvider;
import io.casehub.platform.agent.AgentSession;
import io.casehub.platform.agent.AgentSessionConfig;
import io.casehub.platform.agent.AgentSessionInit;
import io.smallrye.mutiny.Multi;

/**
 * Test stand-in for the platform NoOpAgentProvider, removed in platform d38467db (#1208):
 * every invocation yields no events, so the provisioner sees an empty diagnosis.
 */
final class NoOpAgentProvider implements AgentProvider {

    @Override
    public Multi<AgentEvent> invoke(AgentSessionConfig config) {
        return Multi.createFrom().empty();
    }

    @Override
    public AgentSession openSession(AgentSessionInit init) {
        throw new UnsupportedOperationException("NoOpAgentProvider does not open sessions");
    }
}
