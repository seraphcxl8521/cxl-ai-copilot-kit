package com.cxl.ai.copilot.oauth.api;

import com.cxl.ai.copilot.core.error.AiException;
import com.cxl.ai.copilot.core.principal.PrincipalContext;
import com.cxl.ai.copilot.core.principal.PrincipalResolver;
import com.cxl.ai.copilot.core.security.AiAuditSink;
import com.cxl.ai.copilot.core.web.ApiResponse;
import com.cxl.ai.copilot.oauth.autoconfigure.AgentOAuthProperties;
import com.cxl.ai.copilot.oauth.model.OAuthModels;
import com.cxl.ai.copilot.oauth.security.OriginGuard;
import com.cxl.ai.copilot.oauth.service.OAuthAuthorizationService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/agent/grants")
public class AgentGrantController {

    private final OAuthAuthorizationService authorizationService;
    private final AiAuditSink auditSink;
    private final PrincipalResolver principalResolver;
    private final AgentOAuthProperties properties;

    public AgentGrantController(OAuthAuthorizationService authorizationService,
                                AiAuditSink auditSink,
                                PrincipalResolver principalResolver,
                                AgentOAuthProperties properties) {
        this.authorizationService = authorizationService;
        this.auditSink = auditSink;
        this.principalResolver = principalResolver;
        this.properties = properties;
    }

    @GetMapping
    public ApiResponse<List<OAuthModels.GrantView>> list() {
        return ApiResponse.ok(authorizationService.listGrants(requirePrincipal()));
    }

    @PostMapping("/{grantId}/revoke")
    public ApiResponse<OAuthModels.GrantView> revoke(@PathVariable long grantId, HttpServletRequest request) {
        OriginGuard.verifySameOrigin(properties, request);
        PrincipalContext principal = requirePrincipal();
        OAuthModels.GrantView view = authorizationService.revokeGrant(principal, grantId);
        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("grantId", grantId);
        metadata.put("clientId", view.clientId());
        auditSink.record(principal, "AGENT_GRANT_REVOKED", "OAUTH_GRANT", true, 0L, metadata);
        return ApiResponse.ok(view);
    }

    private PrincipalContext requirePrincipal() {
        return principalResolver.resolveCurrent()
                .orElseThrow(() -> AiException.unauthorized("Unauthenticated principal"));
    }
}
