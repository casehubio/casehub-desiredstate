package io.casehub.desiredstate.plugin.runtime;

import io.casehub.plugin.manifest.*;
import io.casehub.desiredstate.plugin.model.*;
import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.Map;
import static org.assertj.core.api.Assertions.*;

class ResourceCapabilityPublisherTest {

    static PluginModel model(String type, String version, PluginCapabilities caps) {
        return new PluginModel(
            new PluginHeader(type, version, "30s", Map.of(), "A test resource", caps),
            null, List.of(), null, List.of(), null, null);
    }

    @Test
    void headerType_mapsToIdentityName_andProvidesResourceType() {
        var caps = new PluginCapabilities(
            List.of(new Capability("resource.type", "test-resource", "1")),
            List.of());
        var publisher = new ResourceCapabilityPublisher(List.of(model("test-resource", "1", caps)));
        var manifests = publisher.discover();

        assertThat(manifests).hasSize(1);
        var m = manifests.get(0);
        assertThat(m.identity().name()).isEqualTo("test-resource");
        assertThat(m.identity().version()).isEqualTo("1");
        assertThat(m.capabilities().provides())
            .contains(new Capability("resource.type", "test-resource", "1"));
    }

    @Test
    void requiredPrimitives_mapToStepPrimitiveCapabilities() {
        var caps = new PluginCapabilities(
            List.of(new Capability("resource.type", "test-resource", "1")),
            List.of(new Capability("step.primitive", "rest-call", null)));
        var publisher = new ResourceCapabilityPublisher(List.of(model("test-resource", "1", caps)));
        var m = publisher.discover().get(0);

        assertThat(m.capabilities().requires())
            .contains(new Capability("step.primitive", "rest-call", null));
    }

    @Test
    void noCapabilities_producesEmptyRequires() {
        var publisher = new ResourceCapabilityPublisher(
            List.of(model("simple", "1", PluginCapabilities.NONE)));
        var m = publisher.discover().get(0);

        assertThat(m.capabilities().requires()).isEmpty();
    }

    @Test
    void allManifests_haveReferencedMode_andYamlResourceFormat() {
        var publisher = new ResourceCapabilityPublisher(
            List.of(model("x", "1", PluginCapabilities.NONE)));
        var m = publisher.discover().get(0);

        assertThat(m.content().mode()).isEqualTo(ContentMode.REFERENCED);
        assertThat(m.content().format()).isEqualTo("yaml-resource");
    }

    @Test
    void emptyPluginList_returnsEmptyList() {
        var publisher = new ResourceCapabilityPublisher(List.of());
        assertThat(publisher.discover()).isEmpty();
    }
}
