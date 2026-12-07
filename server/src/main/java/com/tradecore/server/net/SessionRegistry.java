package com.tradecore.server.net;

import com.tradecore.common.protocol.Message;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArraySet;

/** Logged-in connections by trader. A trader may be connected more than once. */
public final class SessionRegistry {

    private final Map<String, Set<ClientConnection>> byTrader = new ConcurrentHashMap<>();

    public void add(String traderId, ClientConnection connection) {
        byTrader.computeIfAbsent(traderId, id -> new CopyOnWriteArraySet<>()).add(connection);
    }

    public void remove(ClientConnection connection) {
        String traderId = connection.traderId();
        if (traderId == null) {
            return;
        }
        byTrader.computeIfPresent(traderId, (id, set) -> {
            set.remove(connection);
            return set.isEmpty() ? null : set;
        });
    }

    /** Sends to every connection of one trader. */
    public void sendTo(String traderId, Message message) {
        Set<ClientConnection> connections = byTrader.get(traderId);
        if (connections != null) {
            connections.forEach(c -> c.send(message));
        }
    }

    /** Sends to every logged-in connection. */
    public void broadcast(Message message) {
        byTrader.values().forEach(set -> set.forEach(c -> c.send(message)));
    }

    public int connectionCount() {
        return byTrader.values().stream().mapToInt(Set::size).sum();
    }
}
