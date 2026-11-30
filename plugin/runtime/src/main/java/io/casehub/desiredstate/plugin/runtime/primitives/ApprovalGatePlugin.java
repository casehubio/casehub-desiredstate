package io.casehub.desiredstate.plugin.runtime.primitives;

import io.casehub.yaml.plugin.api.Execute;
import io.casehub.yaml.plugin.api.Optional;
import io.casehub.yaml.plugin.api.Plugin;
import io.casehub.yaml.plugin.api.Result;

import java.util.Map;

@Plugin(value = "approval-gate", capability = "desired-state",
        description = "Block step execution pending approval")
public record ApprovalGatePlugin(
        @Optional String reason,
        @Optional String approver,
        @Optional String name) {

    @Execute
    public Result run() {
        return Result.of(Map.of(
                "gateName", name != null ? name : "approval-gate",
                "reason", reason != null ? reason : "approval required",
                "status", "pending",
                "approver", approver != null ? approver : ""));
    }
}
