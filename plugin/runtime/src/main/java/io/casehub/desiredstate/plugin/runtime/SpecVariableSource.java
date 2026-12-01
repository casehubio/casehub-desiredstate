package io.casehub.desiredstate.plugin.runtime;

import io.casehub.yaml.plugin.api.DomainVariableSource;

import java.util.Map;

public class SpecVariableSource implements DomainVariableSource {

    private final Map<String, Object> specFields;

    public SpecVariableSource(Map<String, Object> specFields) {
        this.specFields = specFields;
    }

    @Override
    public String prefix() {
        return "spec";
    }

    @Override
    public Object resolve(String path) {
        return specFields.get(path);
    }
}
