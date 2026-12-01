package io.casehub.desiredstate.plugin.model;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.casehub.yaml.step.catalog.AptPluginSource;
import io.casehub.yaml.step.catalog.CompositePluginRegistry;
import io.casehub.yaml.step.catalog.ResolvedStep;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;

class PluginParserWalkerTest {

    private static CompositePluginRegistry registry;

    @BeforeAll
    static void setup() {
        registry = new CompositePluginRegistry();
        new AptPluginSource(new ObjectMapper()).populate(registry);
    }

    @Test
    void walkerResolvesControlFlowInActualStateSteps() throws Exception {
        String yaml = """
                plugin:
                  type: test-ctrl
                  version: 1
                spec:
                  fields:
                    host:
                      type: string
                actual-state:
                  steps:
                    - if:
                        condition: "${spec.host} != null"
                      then:
                        - compare-state:
                            present-when: "${spec.host} == active"
                      else:
                        - compare-state:
                            absent-when: "true"
                provisioner:
                  provision:
                    steps:
                      - approval-gate:
                          reason: "provision"
                  deprovision:
                    steps:
                      - approval-gate:
                          reason: "deprovision"
                cbr:
                  features: []
                  outcome-signals: {}
                ras:
                  situations: []
                """;
        var input = new ByteArrayInputStream(yaml.getBytes(StandardCharsets.UTF_8));
        var model = PluginParser.parse(input, registry);

        assertThat(model.actualStateSteps()).hasSize(1);
        assertThat(model.actualStateSteps().get(0)).isInstanceOf(ResolvedStep.IfElseStep.class);
    }

    @Test
    void walkerResolvesFlatStepsUnchanged() throws Exception {
        String yaml = """
                plugin:
                  type: test-flat
                  version: 1
                spec:
                  fields:
                    target:
                      type: string
                actual-state:
                  steps:
                    - compare-state:
                        present-when: "${spec.target} == active"
                provisioner:
                  provision:
                    steps:
                      - approval-gate:
                          reason: "provision"
                  deprovision:
                    steps:
                      - approval-gate:
                          reason: "deprovision"
                cbr:
                  features: []
                  outcome-signals: {}
                ras:
                  situations: []
                """;
        var input = new ByteArrayInputStream(yaml.getBytes(StandardCharsets.UTF_8));
        var model = PluginParser.parse(input, registry);

        assertThat(model.actualStateSteps()).hasSize(1);
        assertThat(model.actualStateSteps().get(0)).isInstanceOf(ResolvedStep.PluginStep.class);
    }
}
