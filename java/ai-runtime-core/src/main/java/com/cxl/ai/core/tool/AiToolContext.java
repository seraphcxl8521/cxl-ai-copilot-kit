package com.cxl.ai.core.tool;

import com.cxl.ai.core.principal.PrincipalContext;

public record AiToolContext(
        PrincipalContext principal,
        AiToolChannel channel,
        String clientId,
        String grantId
) {
}
