package io.casehub.desiredstate.plugin.runtime;

import java.io.IOException;
import java.io.InputStream;
import java.util.Properties;

public record RuntimeVersion(String version) {

    private static final String POM_PROPERTIES =
        "META-INF/maven/io.casehub/casehub-desiredstate-api/pom.properties";

    public static RuntimeVersion detect() {
        try (InputStream is = Thread.currentThread().getContextClassLoader()
                .getResourceAsStream(POM_PROPERTIES)) {
            if (is == null) {
                return new RuntimeVersion("unknown");
            }
            Properties props = new Properties();
            props.load(is);
            return new RuntimeVersion(props.getProperty("version", "unknown"));
        } catch (IOException e) {
            return new RuntimeVersion("unknown");
        }
    }

    public static RuntimeVersion of(String version) {
        return new RuntimeVersion(version);
    }
}
