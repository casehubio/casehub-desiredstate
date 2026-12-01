package io.casehub.desiredstate.plugin.runtime;

import io.casehub.yaml.plugin.api.DomainVariableSource;

import java.util.Map;

public class AuthVariableSource implements DomainVariableSource {

    private final Map<String, Map<String, String>> authMap;

    public AuthVariableSource(Map<String, Map<String, String>> authMap) {
        this.authMap = authMap;
    }

    @Override
    public String prefix() {
        return "auth";
    }

    @Override
    public Object resolve(String path) {
        return authMap.get(path);
    }
}
