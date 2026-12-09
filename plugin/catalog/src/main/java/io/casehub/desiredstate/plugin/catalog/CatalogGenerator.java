package io.casehub.desiredstate.plugin.catalog;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import io.casehub.desiredstate.plugin.model.PluginHeader;
import io.casehub.desiredstate.plugin.model.PluginModel;
import io.casehub.desiredstate.plugin.model.PluginParser;
import io.casehub.desiredstate.plugin.model.PluginRequires;

import java.io.IOException;
import java.io.InputStream;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

public class CatalogGenerator {

    private static final ObjectMapper MAPPER = new ObjectMapper()
        .registerModule(new JavaTimeModule())
        .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
        .enable(SerializationFeature.INDENT_OUTPUT);

    private final String runtimeVersion;
    private final List<CatalogEntry> entries = new ArrayList<>();

    public CatalogGenerator(String runtimeVersion) {
        this.runtimeVersion = runtimeVersion;
    }

    public void addPlugin(InputStream pluginYaml, MavenCoordinates maven) throws IOException {
        PluginModel  model  = PluginParser.parse(pluginYaml);
        PluginHeader header = model.header();

        PluginRequires req = header.requires();
        CatalogRequires catalogRequires = (req == null || req.equals(PluginRequires.NONE))
                                          ? new CatalogRequires(null, List.of(), List.of())
                                          : new CatalogRequires(
                req.runtimeVersionRange().orElse(null),
                req.primitives(),
                req.types());

        entries.add(new CatalogEntry(
                "plugin",
                header.type(),
                header.version(),
                header.description(),
                false,
                null,
                maven,
                catalogRequires,
                new PluginProvides(List.of(header.type()), List.of())
        ));
    }

    public PluginCatalog build() {
        return new PluginCatalog(1, Instant.now(), runtimeVersion, List.copyOf(entries));
    }

    public static String toJson(PluginCatalog catalog) throws IOException {
        return MAPPER.writeValueAsString(catalog);
    }

    public static PluginCatalog fromJson(String json) throws IOException {
        return MAPPER.readValue(json, PluginCatalog.class);
    }
}
