package com.tradecore.server.net;

import com.tradecore.common.protocol.LoginRequest;
import com.tradecore.common.protocol.LoginResponse;
import com.tradecore.common.protocol.Message;
import com.tradecore.common.protocol.ServerHello;
import com.tradecore.common.security.CredentialCipher;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InvalidClassException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.net.Socket;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.security.PublicKey;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * One connected client, with two threads of its own. The reader thread logs
 * the client in and hands every request to the {@link RequestHandler}. The
 * writer thread drains an outbound queue, so a broadcast never waits on a slow
 * client's socket; a client that falls too far behind is disconnected.
 *
 * <p>Both are <em>virtual</em> threads (Java 21). A virtual thread costs a few
 * kilobytes rather than a platform thread's megabyte of stack, and while it
 * waits on its socket or queue the JVM parks it and frees the underlying
 * carrier thread for other work. So the code keeps the simple
 * thread-per-connection style from the networking lecture, yet thousands of
 * clients need only a handful of operating system threads. Code these threads
 * run must not block inside {@code synchronized} (in Java 21 that pins the
 * carrier thread); use a {@link java.util.concurrent.locks.ReentrantLock}.
 */
public final class ClientConnection implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(ClientConnection.class);

    static final int LOGIN_TIMEOUT_MILLIS = 30_000;
    static final int OUTBOUND_CAPACITY = 10_000;
    private static final Message CLOSE = new Message() {
        private static final long serialVersionUID = 1L;
    };

    private final long id;
    private final Socket socket;
    private final RequestHandler handler;
    private final BlockingQueue<Message> outbound = new ArrayBlockingQueue<>(OUTBOUND_CAPACITY);
    private final AtomicBoolean closed = new AtomicBoolean();
    private volatile String traderId;
    private volatile PublicKey signingKey;
    /** Random bytes for this connection; the client's encrypted password must be bound to them. */
    private final byte[] nonce = CredentialCipher.newNonce();

    ClientConnection(long id, Socket socket, RequestHandler handler) {
        this.id = id;
        this.socket = socket;
        this.handler = handler;
    }

    /** Opens the streams and starts the reader and writer threads. */
    void start() throws IOException {
        socket.setTcpNoDelay(true);
        // Write and flush the stream header first, or both ends block waiting for the other's header.
        ObjectOutputStream out = new ObjectOutputStream(new BufferedOutputStream(socket.getOutputStream()));
        out.flush();
        ObjectInputStream in = new ObjectInputStream(new BufferedInputStream(socket.getInputStream()));
        in.setObjectInputFilter(ProtocolFilter.FILTER);

        // One reader and one writer per client, as in the networking lecture's multi-client server,
        // so a slow client never blocks anyone else. Virtual threads (always daemon) keep that cheap.
        Thread reader = Thread.ofVirtual().name("client-" + id + "-in").unstarted(() -> readLoop(in));
        Thread writer = Thread.ofVirtual().name("client-" + id + "-out").unstarted(() -> writeLoop(out));
        writer.start();
        // The server speaks first: its public key (to encrypt the password with) and this connection's nonce.
        send(new ServerHello(handler.serverPublicKey(), nonce));
        reader.start();
    }

    /** This connection's nonce, as sent in its {@code ServerHello}. */
    public byte[] nonce() {
        return nonce.clone();
    }

    /** The logged-in trader, or null before login. */
    public String traderId() {
        return traderId;
    }

    public long id() {
        return id;
    }

    /** The public key this client logged in with; its orders must verify against it. */
    public PublicKey signingKey() {
        return signingKey;
    }

    public void setSigningKey(PublicKey key) {
        this.signingKey = key;
    }

    /**
     * Queues a message for this client. Never blocks; returns false (and
     * disconnects the client) if its queue is full or it is already closed.
     */
    public boolean send(Message message) {
        if (closed.get()) {
            return false;
        }
        if (!outbound.offer(message)) {
            LOG.warn("Client {} ({}) is {} messages behind; disconnecting", id, traderId, OUTBOUND_CAPACITY);
            close();
            return false;
        }
        return true;
    }

    public boolean isClosed() {
        return closed.get();
    }

    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        outbound.clear();
        outbound.offer(CLOSE);
        try {
            socket.close();
        } catch (IOException e) {
            LOG.debug("Closing client {}", id, e);
        }
        handler.disconnected(this);
        LOG.info("Client {} ({}) disconnected", id, traderId);
    }

    private void readLoop(ObjectInputStream in) {
        boolean loginRefused = false;
        try {
            if (!login(in)) {
                loginRefused = true;
                return;
            }
            while (!closed.get()) {
                Object received = in.readObject();
                if (received instanceof Message message) {
                    handler.handle(this, message);
                } else {
                    LOG.warn("Client {} sent a non-message {}; ignoring", id, received.getClass().getName());
                }
            }
        } catch (EOFException | SocketException e) {
            // Client went away or we closed the socket.
        } catch (SocketTimeoutException e) {
            LOG.info("Client {} did not log in within {} ms", id, LOGIN_TIMEOUT_MILLIS);
        } catch (InvalidClassException e) {
            LOG.warn("Client {} sent a class the protocol does not allow: {}", id, e.getMessage());
        } catch (IOException | ClassNotFoundException | RuntimeException e) {
            LOG.warn("Client {} protocol error: {}", id, e.toString());
        } finally {
            if (loginRefused) {
                closeAfterPendingWrites();
            } else {
                close();
            }
        }
    }

    /** Lets the writer send what is queued (such as a login refusal), then closes. */
    private void closeAfterPendingWrites() {
        if (!outbound.offer(CLOSE)) {
            close();
        }
    }

    private boolean login(ObjectInputStream in) throws IOException, ClassNotFoundException {
        socket.setSoTimeout(LOGIN_TIMEOUT_MILLIS);
        Object first = in.readObject();
        if (!(first instanceof LoginRequest request)) {
            send(LoginResponse.rejected("log in first"));
            return false;
        }
        LoginResponse response = handler.login(this, request);
        if (response.ok()) {
            traderId = response.traderId();
        }
        send(response);
        if (!response.ok()) {
            return false;
        }
        socket.setSoTimeout(0);
        LOG.info("Client {} logged in as {} from {}", id, traderId, socket.getRemoteSocketAddress());
        return true;
    }

    private void writeLoop(ObjectOutputStream out) {
        try {
            while (true) {
                Message message = outbound.take();
                if (message == CLOSE) {
                    break;
                }
                out.writeObject(message);
                // Forget written objects, or a re-sent object arrives in its first-sent state.
                out.reset();
                if (outbound.isEmpty()) {
                    out.flush();
                }
            }
            out.flush();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (IOException e) {
            LOG.debug("Client {} write failed: {}", id, e.toString());
        } finally {
            close();
        }
    }
}
