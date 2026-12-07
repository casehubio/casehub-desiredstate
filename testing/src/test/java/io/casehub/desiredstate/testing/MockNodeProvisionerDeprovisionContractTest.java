package io.casehub.desiredstate.testing;

import io.casehub.desiredstate.api.DesiredNode;
import io.casehub.desiredstate.api.DesiredStateGraph;
import io.casehub.desiredstate.api.HumanGating;
import io.casehub.desiredstate.api.NodeId;
import io.casehub.desiredstate.api.NodeProvisioner;
import io.casehub.desiredstate.api.NodeType;

class MockNodeProvisionerDeprovisionContractTest extends DeprovisionContractTest {

    @Override
    protected NodeProvisioner createProvisioner() {
        MockNodeProvisioner mock = new MockNodeProvisioner();
        mock.setHandledTypes(java.util.Set.of(NodeType.of("test:node")));
        return mock;
    }

    @Override
    protected DesiredNode sampleNode() {
        return new DesiredNode(NodeId.of("test-node"), () -> NodeType.of("test:node"), HumanGating.NONE);
    }

    @Override
    protected DesiredStateGraph sampleGraph() {
        return new io.casehub.desiredstate.runtime.DefaultDesiredStateGraphFactory().empty();
    }

    @Override
    protected String sampleTenancyId() {
        return "test-tenant";
    }
}
