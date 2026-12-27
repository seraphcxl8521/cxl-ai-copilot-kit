package com.cxl.ai.copilot.core.tool;

import com.cxl.ai.copilot.core.principal.PrincipalContext;

public record AiToolContext(
        PrincipalContext principal,
        AiToolChannel channel,
        String clientId,
        String grantId
) {
}
