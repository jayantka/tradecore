package com.tradecore.server;

import com.tradecore.common.model.Order;
import com.tradecore.common.protocol.LoginRequest;
import com.tradecore.common.protocol.LoginResponse;
import com.tradecore.common.protocol.Message;
import com.tradecore.common.protocol.PlaceOrderRequest;
import com.tradecore.common.protocol.ServerHello;
import com.tradecore.common.security.CredentialCipher;
import com.tradecore.common.security.OrderSignatures;
import com.tradecore.common.security.SealedSecret;
import java.io.EOFException;
import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.net.Socket;
import java.security.KeyPair;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * A bare protocol client for tests: object streams over a socket, received
 * messages queued. It has its own RSA key pair and signs the orders it places.
 */
final class TestClient implements AutoCloseable {

    static final String PASSWORD = "secret-pw";
    static final KeyPair DEFAULT_KEYS = OrderSignatures.newKeyPair();

    /** Clients share one key pair unless a test needs another: generating RSA keys is slow. */
    KeyPair keys = DEFAULT_KEYS;

    private final Socket socket;
    private final ObjectOutputStream out;
    private final BlockingQueue<Object> received = new LinkedBlockingQueue<>();
    private volatile boolean disconnected;
    private ServerHello hello;

    TestClient(int port) throws IOException {
        socket = new Socket("localhost", port);
        out = new ObjectOutputStream(socket.getOutputStream());
        out.flush();
        ObjectInputStream in = new ObjectInputStream(socket.getInputStream());
        Thread reader = new Thread(() -> {
            try {
                while (true) {
                    received.add(in.readObject());
                }
            } catch (EOFException e) {
                // server closed
            } catch (IOException | ClassNotFoundException e) {
                // socket closed
            } finally {
                disconnected = true;
            }
        }, "test-client-reader");
        reader.setDaemon(true);
        reader.start();
    }

    /** Connects and logs in, failing the test if the login is refused. */
    static TestClient loggedIn(int port, String user) throws Exception {
        TestClient client = new TestClient(port);
        LoginResponse response = client.login(user, PASSWORD);
        if (!response.ok()) {
            throw new AssertionError("login failed: " + response.reason());
        }
        return client;
    }

    LoginResponse login(String user, String password) throws Exception {
        return login(user, password, LoginRequest.Mode.SIGN_IN_OR_CREATE);
    }

    /** Logs in the way the real client does: password encrypted with the key from the server's hello. */
    LoginResponse login(String user, String password, LoginRequest.Mode mode) throws Exception {
        send(new LoginRequest(user, seal(password), keys.getPublic().getEncoded(), mode));
        return next(LoginResponse.class);
    }

    /** The server's hello: it is always the first message on a connection. */
    ServerHello hello() throws Exception {
        if (hello == null) {
            hello = next(ServerHello.class);
        }
        return hello;
    }

    SealedSecret seal(String password) throws Exception {
        ServerHello h = hello();
        return CredentialCipher.seal(password.toCharArray(), CredentialCipher.decodePublicKey(h.serverPublicKey()),
                h.nonce());
    }

    /** Signs the order with this client's key and sends it. */
    void place(Order order) throws IOException {
        send(new PlaceOrderRequest(order, OrderSignatures.sign(order, keys.getPrivate())));
    }

    void send(Object message) throws IOException {
        out.writeObject(message);
        out.reset();
        out.flush();
    }

    /** Waits for the next message of the given type, skipping others. */
    <T extends Message> T next(Class<T> type) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 5_000;
        while (System.currentTimeMillis() < deadline) {
            Object message = received.poll(100, TimeUnit.MILLISECONDS);
            if (type.isInstance(message)) {
                return type.cast(message);
            }
        }
        throw new AssertionError("no " + type.getSimpleName() + " within 5 s");
    }

    /** True once the server has closed the connection (waits up to 5 s). */
    boolean awaitDisconnect() throws InterruptedException {
        long deadline = System.currentTimeMillis() + 5_000;
        while (!disconnected && System.currentTimeMillis() < deadline) {
            Thread.sleep(20);
        }
        return disconnected;
    }

    @Override
    public void close() throws IOException {
        socket.close();
    }
}
