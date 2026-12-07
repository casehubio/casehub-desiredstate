package io.casehub.desiredstate.testing;

import io.casehub.desiredstate.api.DeprovisionContext;
import io.casehub.desiredstate.api.DeprovisionResult;
import io.casehub.desiredstate.api.DesiredNode;
import io.casehub.desiredstate.api.DesiredStateGraph;
import io.casehub.desiredstate.api.NodeProvisioner;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * TCK for the {@link NodeProvisioner#deprovision} idempotency contract.
 * Domain provisioner implementations extend this and supply their own
 * fixtures via the abstract factory methods.
 */
public abstract class DeprovisionContractTest {

    protected abstract NodeProvisioner createProvisioner();
    protected abstract DesiredNode sampleNode();
    protected abstract DesiredStateGraph sampleGraph();
    protected abstract String sampleTenancyId();

    private NodeProvisioner provisioner;

    @BeforeEach
    void setUp() {
        provisioner = createProvisioner();
    }

    @Test
    void deprovisionTwice_secondCallDoesNotFail() {
        DesiredNode node = sampleNode();
        DeprovisionContext ctx = new DeprovisionContext(sampleTenancyId(), sampleGraph());

        DeprovisionResult first = provisioner.deprovision(node, ctx);
        assertThat(first).isNotNull();

        DeprovisionResult second = provisioner.deprovision(node, ctx);
        assertThat(second).isNotInstanceOf(DeprovisionResult.Failed.class);
    }

    @Test
    void deprovisionReturnsNonNull() {
        DesiredNode node = sampleNode();
        DeprovisionContext ctx = new DeprovisionContext(sampleTenancyId(), sampleGraph());

        assertThat(provisioner.deprovision(node, ctx)).isNotNull();
    }

    @Test
    void deprovisionDoesNotThrow() {
        DesiredNode node = sampleNode();
        DeprovisionContext ctx = new DeprovisionContext(sampleTenancyId(), sampleGraph());

        provisioner.deprovision(node, ctx);
        // no exception = contract satisfied
    }
}
