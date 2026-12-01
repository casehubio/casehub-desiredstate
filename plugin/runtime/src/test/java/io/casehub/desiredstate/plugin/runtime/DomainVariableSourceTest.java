package io.casehub.desiredstate.plugin.runtime;

import io.casehub.yaml.plugin.api.DomainVariableSource;
import io.casehub.yaml.core.resolver.VariableResolver;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class DomainVariableSourceTest {

    @Test
    void specVariableSourceResolvesFields() {
        var source = new SpecVariableSource(Map.of("name", "test-svc", "port", 8080));

        assertThat(source.prefix()).isEqualTo("spec");
        assertThat(source.resolve("name")).isEqualTo("test-svc");
        assertThat(source.resolve("port")).isEqualTo(8080);
        assertThat(source.resolve("nonexistent")).isNull();
    }

    @Test
    void authVariableSourceResolvesCredentials() {
        var source = new AuthVariableSource(Map.of(
                "mock-api", Map.of("token", "secret", "endpoint", "api.local")));

        assertThat(source.prefix()).isEqualTo("auth");
        assertThat(source.resolve("mock-api")).isInstanceOf(Map.class);
        assertThat(source.resolve("nonexistent")).isNull();
    }

    @Test
    void domainSourcesIntegrateWithVariableResolver() {
        var spec = new SpecVariableSource(Map.of("host", "example.com"));
        var auth = new AuthVariableSource(Map.of(
                "api", Map.of("key", "abc123")));

        var resolver = new VariableResolver(Map.of(), Set.of())
                .withDomainSources(List.of(spec, auth));

        assertThat(resolver.resolve("${spec.host}")).isEqualTo("example.com");
        assertThat(resolver.resolve("${auth.api}")).isInstanceOf(Map.class);
    }
}
