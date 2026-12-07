package com.tradecore.server;

import com.tradecore.common.protocol.LoginRequest;
import com.tradecore.common.protocol.LoginResponse;
import com.tradecore.common.protocol.Message;
import java.io.EOFException;
import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.net.Socket;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/** A bare protocol client for tests: object streams over a socket, received messages queued. */
final class TestClient implements AutoCloseable {

    private final Socket socket;
    private final ObjectOutputStream out;
    private final BlockingQueue<Object> received = new LinkedBlockingQueue<>();
    private volatile boolean disconnected;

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
        client.send(new LoginRequest(user, "pw"));
        LoginResponse response = client.next(LoginResponse.class);
        if (!response.ok()) {
            throw new AssertionError("login failed: " + response.reason());
        }
        return client;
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
