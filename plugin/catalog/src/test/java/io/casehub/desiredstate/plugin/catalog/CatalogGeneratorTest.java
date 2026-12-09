package io.casehub.desiredstate.plugin.catalog;

import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class CatalogGeneratorTest {

    @Test
    void generateFromPluginYaml() throws Exception {
        InputStream yaml = getClass().getResourceAsStream("/test-plugins/monitoring-endpoint.yaml");
        assertThat(yaml).isNotNull();

        MavenCoordinates coords = new MavenCoordinates(
            "io.casehub.plugins", "casehub-plugin-monitoring", "1.4.0");

        CatalogGenerator generator = new CatalogGenerator("1.4.0");
        generator.addPlugin(yaml, coords);
        PluginCatalog catalog = generator.build();

        assertThat(catalog.catalogVersion()).isEqualTo(1);
        assertThat(catalog.runtimeVersion()).isEqualTo("1.4.0");
        assertThat(catalog.entries()).hasSize(1);

        CatalogEntry entry = catalog.entries().get(0);
        assertThat(entry.kind()).isEqualTo("plugin");
        assertThat(entry.type()).isEqualTo("monitoring-endpoint");
        assertThat(entry.version()).isEqualTo("1.0.0");
        assertThat(entry.maven().groupId()).isEqualTo("io.casehub.plugins");
        assertThat(entry.deprecated()).isFalse();
        assertThat(entry.provides().types()).containsExactly("monitoring-endpoint");
    }

    @Test
    void jsonRoundTrip() throws Exception {
        PluginCatalog catalog = new PluginCatalog(1, Instant.parse("2026-12-09T10:00:00Z"),
            "1.4.0", List.of(new CatalogEntry("plugin", "test-type", "1.0.0",
                "A test plugin", false, null,
                new MavenCoordinates("io.test", "test", "1.0.0"),
                new CatalogRequires("[1.0,2.0)", List.of("rest-call"), List.of()),
                new PluginProvides(List.of("test-type"), List.of()))));

        String json = CatalogGenerator.toJson(catalog);
        PluginCatalog parsed = CatalogGenerator.fromJson(json);

        assertThat(parsed.catalogVersion()).isEqualTo(1);
        assertThat(parsed.entries()).hasSize(1);
        assertThat(parsed.entries().get(0).type()).isEqualTo("test-type");
        assertThat(parsed.entries().get(0).requires().runtimeVersionRange()).isEqualTo("[1.0,2.0)");
    }

    @Test
    void multiplePluginsProduceMultipleEntries() throws Exception {
        CatalogGenerator generator = new CatalogGenerator("1.0.0");

        try (InputStream yaml1 = getClass().getResourceAsStream("/test-plugins/monitoring-endpoint.yaml")) {
            generator.addPlugin(yaml1, new MavenCoordinates("io.test", "plugin-a", "1.0.0"));
        }

        try (InputStream yaml2 = getClass().getResourceAsStream("/test-plugins/monitoring-endpoint.yaml")) {
            generator.addPlugin(yaml2, new MavenCoordinates("io.test", "plugin-b", "1.0.0"));
        }

        PluginCatalog catalog = generator.build();
        assertThat(catalog.entries()).hasSize(2);
    }

    @Test
    void jsonContainsExpectedFields() throws Exception {
        PluginCatalog catalog = new PluginCatalog(1, Instant.parse("2026-12-09T10:00:00Z"),
            "1.0.0", List.of(new CatalogEntry("plugin", "test", "1.0.0",
                null, true, "replacement-type",
                new MavenCoordinates("io.test", "test", "1.0.0"),
                new CatalogRequires(null, List.of(), List.of()),
                new PluginProvides(List.of("test"), List.of()))));

        String json = CatalogGenerator.toJson(catalog);
        assertThat(json).contains("\"catalogVersion\" : 1");
        assertThat(json).contains("\"deprecated\" : true");
        assertThat(json).contains("\"supersededBy\" : \"replacement-type\"");
        assertThat(json).contains("\"kind\" : \"plugin\"");
    }
}
