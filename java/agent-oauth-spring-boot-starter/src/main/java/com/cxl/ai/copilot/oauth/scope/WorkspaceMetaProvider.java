package com.cxl.ai.copilot.oauth.scope;

import com.cxl.ai.copilot.core.principal.PrincipalContext;

public interface WorkspaceMetaProvider {

    record WorkspaceMeta(String workspaceName) {
    }

    WorkspaceMeta workspace(PrincipalContext principal);
}
