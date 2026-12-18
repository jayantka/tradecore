package com.tradecore.server.net;

import com.tradecore.common.protocol.LoginRequest;
import com.tradecore.common.protocol.LoginResponse;
import com.tradecore.common.protocol.Message;
import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Accepts TCP connections and gives each client its own {@link ClientConnection}. */
public final class SocketListener implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(SocketListener.class);

    private final ServerSocket serverSocket;
    private final RequestHandler handler;
    private final AtomicLong nextId = new AtomicLong(1);
    private final Set<ClientConnection> connections = ConcurrentHashMap.newKeySet();
    private final Thread acceptor;

    /** Binds the port (0 picks a free one) and starts accepting. */
    public SocketListener(int port, RequestHandler handler) throws IOException {
        this.serverSocket = new ServerSocket(port);
        this.handler = handler;
        this.acceptor = new Thread(this::acceptLoop, "acceptor");
        acceptor.start();
        LOG.info("Listening on port {}", port());
    }

    public int port() {
        return serverSocket.getLocalPort();
    }

    private void acceptLoop() {
        while (!serverSocket.isClosed()) {
            try {
                Socket socket = serverSocket.accept();
                ClientConnection connection = new ClientConnection(nextId.getAndIncrement(), socket,
                        new Tracking(handler));
                connections.add(connection);
                try {
                    connection.start();
                } catch (IOException e) {
                    LOG.warn("Could not start client {}: {}", connection.id(), e.toString());
                    connection.close();
                }
            } catch (IOException e) {
                if (!serverSocket.isClosed()) {
                    LOG.error("Accept failed", e);
                }
            }
        }
    }

    @Override
    public void close() {
        try {
            serverSocket.close();
        } catch (IOException e) {
            LOG.debug("Closing server socket", e);
        }
        connections.forEach(ClientConnection::close);
        try {
            acceptor.join(2_000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** Forgets a connection once it closes. */
    private final class Tracking implements RequestHandler {
        private final RequestHandler delegate;

        Tracking(RequestHandler delegate) {
            this.delegate = delegate;
        }

        @Override
        public byte[] serverPublicKey() {
            return delegate.serverPublicKey();
        }

        @Override
        public LoginResponse login(ClientConnection c, LoginRequest request) {
            return delegate.login(c, request);
        }

        @Override
        public void handle(ClientConnection c, Message message) {
            delegate.handle(c, message);
        }

        @Override
        public void disconnected(ClientConnection c) {
            connections.remove(c);
            delegate.disconnected(c);
        }
    }
}
