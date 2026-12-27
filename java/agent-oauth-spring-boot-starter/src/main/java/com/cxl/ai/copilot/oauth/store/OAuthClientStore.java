package com.cxl.ai.copilot.oauth.store;

import com.cxl.ai.copilot.oauth.model.OAuthClient;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface OAuthClientStore {
    Optional<OAuthClient> findByClientId(String clientId);

    void save(OAuthClient client);

    List<OAuthClient> findByClientIds(Collection<String> clientIds);
}
