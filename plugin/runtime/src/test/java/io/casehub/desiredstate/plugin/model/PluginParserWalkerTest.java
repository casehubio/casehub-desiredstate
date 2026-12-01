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


    @Test
    void provisionStepAnnotationExtracted() throws Exception {
        String yaml = """
                      plugin:
                        type: test-ann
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
                            #@timeout(30s)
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
        var model          = PluginParser.parse(yaml, registry);
        var provisionSteps = model.provisioner().provisionSteps();
        assertThat(provisionSteps).hasSize(1);
        assertThat(provisionSteps.getFirst().decorators()).containsEntry("timeout", "30s");
    }

    @Test
    void deprovisionStepAnnotationExtracted() throws Exception {
        String yaml = """
                      plugin:
                        type: test-ann2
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
                            #@timeout(60s)
                            - approval-gate:
                                reason: "deprovision"
                      cbr:
                        features: []
                        outcome-signals: {}
                      ras:
                        situations: []
                      """;
        var model            = PluginParser.parse(yaml, registry);
        var deprovisionSteps = model.provisioner().deprovisionSteps();
        assertThat(deprovisionSteps).hasSize(1);
        assertThat(deprovisionSteps.getFirst().decorators()).containsEntry("timeout", "60s");
    }

    @Test
    void actualStateStepAnnotationExtracted() throws Exception {
        String yaml = """
                      plugin:
                        type: test-ann3
                        version: 1
                      spec:
                        fields:
                          target:
                            type: string
                      actual-state:
                        steps:
                          #@timeout(10s)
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
        var model            = PluginParser.parse(yaml, registry);
        var actualStateSteps = model.actualStateSteps();
        assertThat(actualStateSteps).hasSize(1);
        assertThat(actualStateSteps.getFirst().decorators()).containsEntry("timeout", "10s");
    }

    @Test
    void multiSectionAnnotationsIndependent() throws Exception {
        String yaml = """
                      plugin:
                        type: test-ann4
                        version: 1
                      spec:
                        fields:
                          target:
                            type: string
                      actual-state:
                        steps:
                          #@timeout(5s)
                          - compare-state:
                              present-when: "${spec.target} == active"
                      provisioner:
                        provision:
                          steps:
                            #@timeout(30s)
                            - approval-gate:
                                reason: "provision"
                        deprovision:
                          steps:
                            #@timeout(60s)
                            - approval-gate:
                                reason: "deprovision"
                      cbr:
                        features: []
                        outcome-signals: {}
                      ras:
                        situations: []
                      """;
        var model = PluginParser.parse(yaml, registry);
        assertThat(model.actualStateSteps().getFirst().decorators()).containsEntry("timeout", "5s");
        assertThat(model.provisioner().provisionSteps().getFirst().decorators()).containsEntry("timeout", "30s");
        assertThat(model.provisioner().deprovisionSteps().getFirst().decorators()).containsEntry("timeout", "60s");
    }

}
