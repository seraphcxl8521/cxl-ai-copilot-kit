package com.cxl.ai.copilot.oauth.scope;

import com.cxl.ai.copilot.core.principal.PrincipalContext;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 提供授权页可勾选的资源范围选项，宿主按自身的资源维度（如项目/区域/工作区）实现。
 */
public interface ResourceScopeCatalogProvider {

    record ResourceScopeOption(String dimension, String value, String label) {
    }

    Map<String, List<ResourceScopeOption>> availableScopes(PrincipalContext principal);

    default Map<String, List<String>> defaultSelection(PrincipalContext principal) {
        Map<String, List<ResourceScopeOption>> available = availableScopes(principal);
        if (available == null || available.isEmpty()) {
            return Map.of();
        }
        Map<String, List<String>> selection = new LinkedHashMap<>();
        for (Map.Entry<String, List<ResourceScopeOption>> entry : available.entrySet()) {
            List<String> values = new ArrayList<>();
            for (ResourceScopeOption option : entry.getValue()) {
                if (option != null && option.value() != null && !values.contains(option.value())) {
                    values.add(option.value());
                }
            }
            selection.put(entry.getKey(), List.copyOf(values));
        }
        return selection;
    }
}
