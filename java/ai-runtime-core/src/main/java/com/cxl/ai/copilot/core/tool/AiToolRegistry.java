package com.cxl.ai.copilot.core.tool;

import com.cxl.ai.copilot.core.principal.PrincipalContext;

import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

public class AiToolRegistry {

    private final Map<String, AiTool> tools;

    public AiToolRegistry(Collection<AiTool> tools) {
        Map<String, AiTool> registered = new LinkedHashMap<>();
        if (tools != null) {
            for (AiTool tool : tools) {
                if (tool == null) {
                    continue;
                }
                String name = tool.name();
                if (name == null || name.isBlank()) {
                    throw new IllegalStateException("AiTool name must not be blank");
                }
                if (registered.putIfAbsent(name, tool) != null) {
                    throw new IllegalStateException("Duplicate AiTool name: " + name);
                }
            }
        }
        this.tools = Collections.unmodifiableMap(registered);
    }

    public List<AiTool> visibleTools(PrincipalContext principal, AiToolChannel channel) {
        if (principal == null || channel == null) {
            return List.of();
        }
        return tools.values().stream()
                .filter(tool -> toolVisible(tool, principal, channel))
                .toList();
    }

    public Optional<AiTool> findVisible(String name, PrincipalContext principal, AiToolChannel channel) {
        if (name == null || principal == null || channel == null) {
            return Optional.empty();
        }
        AiTool tool = tools.get(name);
        if (tool == null || !toolVisible(tool, principal, channel)) {
            return Optional.empty();
        }
        return Optional.of(tool);
    }

    public Optional<AiTool> find(String name) {
        return Optional.ofNullable(name == null ? null : tools.get(name));
    }

    public Map<String, AiTool> all() {
        return tools;
    }

    private static boolean toolVisible(AiTool tool, PrincipalContext principal, AiToolChannel channel) {
        return tool.channels() != null
                && tool.channels().contains(channel)
                && tool.isVisibleTo(principal);
    }
}
