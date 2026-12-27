package com.cxl.ai.copilot.oauth.store;

import com.cxl.ai.copilot.oauth.model.OAuthClient;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

public class InMemoryOAuthClientStore implements OAuthClientStore {

    private final ConcurrentMap<String, OAuthClient> clients = new ConcurrentHashMap<>();

    @Override
    public Optional<OAuthClient> findByClientId(String clientId) {
        return clientId == null ? Optional.empty() : Optional.ofNullable(clients.get(clientId));
    }

    @Override
    public void save(OAuthClient client) {
        clients.put(client.clientId(), client);
    }

    @Override
    public List<OAuthClient> findByClientIds(Collection<String> clientIds) {
        if (clientIds == null || clientIds.isEmpty()) {
            return List.of();
        }
        List<OAuthClient> result = new ArrayList<>();
        for (String clientId : clientIds) {
            OAuthClient client = clients.get(clientId);
            if (client != null) {
                result.add(client);
            }
        }
        return List.copyOf(result);
    }
}
