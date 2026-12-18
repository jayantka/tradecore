package com.tradecore.common.gateway;

import com.tradecore.common.marketdata.BookListener;
import com.tradecore.common.marketdata.QuoteListener;
import com.tradecore.common.marketdata.TradeListener;
import com.tradecore.common.model.LimitOrder;
import com.tradecore.common.model.MarketOrder;
import com.tradecore.common.model.Order;
import com.tradecore.common.model.Side;
import com.tradecore.common.protocol.BookEvent;
import com.tradecore.common.protocol.CancelOrderRequest;
import com.tradecore.common.protocol.LoginRequest;
import com.tradecore.common.protocol.LoginResponse;
import com.tradecore.common.protocol.Message;
import com.tradecore.common.protocol.OrderAck;
import com.tradecore.common.protocol.PlaceOrderRequest;
import com.tradecore.common.protocol.QuoteEvent;
import com.tradecore.common.protocol.ServerHello;
import com.tradecore.common.protocol.TradeEvent;
import com.tradecore.common.security.CredentialCipher;
import com.tradecore.common.security.OrderSignatures;
import com.tradecore.common.security.SealedSecret;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.ObjectInputFilter;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketException;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.SecureRandom;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The real exchange, over TCP: an {@link ExchangeGateway} that logs in to the
 * exchange server, signs every order with a key pair made for the session,
 * and turns the server's broadcasts into listener calls.
 *
 * <p>Threads: one reader thread receives messages and calls the listeners (so
 * listeners run on a gateway thread, never on the Swing thread); one writer
 * thread sends requests, so placing an order never blocks the caller on the
 * socket.
 *
 * <p>Order ids are a random 30-bit session prefix followed by a counter, so
 * they do not repeat across sessions or restarts; the server refuses any id it
 * has seen before.
 */
public final class SocketExchangeGateway implements ExchangeGateway {

    private static final Logger LOG = LoggerFactory.getLogger(SocketExchangeGateway.class);
    private static final int CONNECT_TIMEOUT_MILLIS = 5_000;
    private static final int LOGIN_TIMEOUT_MILLIS = 10_000;
    /** Only the shared protocol classes may be deserialized from the server. */
    private static final ObjectInputFilter FILTER = ObjectInputFilter.Config.createFilter(
            "maxdepth=20;maxarray=100000;com.tradecore.common.**;java.lang.*;java.util.*;!*");
    private static final SecureRandom RANDOM = new SecureRandom();

    private final String host;
    private final int port;
    private final char[] defaultPassword;
    private final long orderIdPrefix = (1L + RANDOM.nextInt(1 << 30)) << 24;
    private final AtomicLong orderSequence = new AtomicLong();

    private final List<TradeListener> tradeListeners = new CopyOnWriteArrayList<>();
    private final List<QuoteListener> quoteListeners = new CopyOnWriteArrayList<>();
    private final List<BookListener> bookListeners = new CopyOnWriteArrayList<>();
    private final List<Consumer<OrderAck>> ackListeners = new CopyOnWriteArrayList<>();

    private final ExecutorService writer;
    private volatile Socket socket;
    private volatile ObjectOutputStream out;
    private volatile KeyPair keys;
    private volatile LoginResponse login;
    private volatile ServerVerifier verifier = (h, p, k) -> { };
    private volatile String serverFingerprint;
    private volatile boolean closed;

    public SocketExchangeGateway(String host, int port) {
        this(host, port, null);
    }

    /**
     * @param defaultPassword used when {@link #connect} is given an empty
     *                        password, for unattended bots; may be null
     */
    public SocketExchangeGateway(String host, int port, char[] defaultPassword) {
        this.host = host;
        this.port = port;
        this.defaultPassword = defaultPassword == null ? null : defaultPassword.clone();
        this.writer = Executors.newSingleThreadExecutor(runnable -> {
            Thread thread = new Thread(runnable, "gateway-writer");
            thread.setDaemon(true);
            return thread;
        });
    }

    /**
     * Decides whether to trust the exchange's public key before the password is
     * sent with it. Throw to refuse (the message is shown to the user).
     */
    @FunctionalInterface
    public interface ServerVerifier {
        void verify(String host, int port, byte[] serverPublicKey) throws IOException;
    }

    /**
     * Connects and signs in, creating the account if it does not exist yet. Bots
     * and the web dashboard use this; the sign-in window says which it means.
     */
    @Override
    public String connect(String username, char[] password) throws IOException {
        return connect(username, password, LoginRequest.Mode.SIGN_IN_OR_CREATE);
    }

    /**
     * Connects and logs in, registering a fresh RSA public key for this session.
     *
     * <p>The server speaks first with a {@link ServerHello}: its public key and
     * a nonce for this connection. After the {@link ServerVerifier} accepts the
     * key, the password is encrypted for it ({@link CredentialCipher#seal}), so
     * it never crosses the network as plain text.
     *
     * @throws IOException if the server cannot be reached or refuses the login
     *         (the message says why, for example a wrong password)
     */
    public synchronized String connect(String username, char[] password, LoginRequest.Mode mode) throws IOException {
        if (login != null) {
            throw new IllegalStateException("already connected as " + login.traderId());
        }
        char[] secret = password.length == 0 && defaultPassword != null ? defaultPassword : password;
        keys = OrderSignatures.newKeyPair();
        Socket s = new Socket();
        try {
            s.connect(new InetSocketAddress(host, port), CONNECT_TIMEOUT_MILLIS);
            s.setTcpNoDelay(true);
            s.setSoTimeout(LOGIN_TIMEOUT_MILLIS);
            ObjectOutputStream output = new ObjectOutputStream(new BufferedOutputStream(s.getOutputStream()));
            output.flush();
            ObjectInputStream input = new ObjectInputStream(new BufferedInputStream(s.getInputStream()));
            input.setObjectInputFilter(FILTER);

            Object first = input.readObject();
            if (!(first instanceof ServerHello hello)) {
                throw new IOException("this is not a TradeCore exchange, or it is an older version");
            }
            verifier.verify(host, port, hello.serverPublicKey());
            SealedSecret sealed;
            try {
                sealed = CredentialCipher.seal(secret, CredentialCipher.decodePublicKey(hello.serverPublicKey()),
                        hello.nonce());
            } catch (GeneralSecurityException e) {
                throw new IOException("could not encrypt the password: " + e.getMessage(), e);
            }
            serverFingerprint = CredentialCipher.fingerprint(hello.serverPublicKey());

            output.writeObject(new LoginRequest(username, sealed, keys.getPublic().getEncoded(), mode));
            output.reset();
            output.flush();
            Object reply = input.readObject();
            if (!(reply instanceof LoginResponse response)) {
                throw new IOException("unexpected reply to login: " + reply.getClass().getSimpleName());
            }
            if (!response.ok()) {
                throw new IOException("login refused: " + response.reason());
            }
            s.setSoTimeout(0);
            socket = s;
            out = output;
            login = response;
            Thread reader = new Thread(() -> readLoop(input), "gateway-reader-" + response.traderId());
            reader.setDaemon(true);
            reader.start();
            LOG.info("Logged in to {}:{} as {}", host, port, response.traderId());
            return response.traderId();
        } catch (IOException | ClassNotFoundException | RuntimeException e) {
            s.close();
            throw e instanceof IOException io ? io : new IOException("could not log in: " + e.getMessage(), e);
        }
    }

    /** Checks the exchange's key before the password is sent; by default every key is accepted. */
    public void setServerVerifier(ServerVerifier verifier) {
        this.verifier = verifier == null ? (h, p, k) -> { } : verifier;
    }

    /** The fingerprint of the exchange's public key, once connected; null before. */
    public String serverFingerprint() {
        return serverFingerprint;
    }

    /** The login reply: symbols and the balances the exchange holds for this trader. Null before connecting. */
    public LoginResponse login() {
        return login;
    }

    @Override
    public List<String> symbols() {
        LoginResponse response = login;
        return response == null ? List.of() : response.symbols();
    }

    @Override
    public long placeLimitOrder(String symbol, Side side, long quantity, long limitPriceCents) {
        long orderId = nextOrderId();
        String traderId = traderId();
        if (traderId == null) {
            rejectLater(orderId, "not connected");
            return orderId;
        }
        try {
            send(signed(new LimitOrder(orderId, traderId, symbol, side, quantity, limitPriceCents,
                    System.currentTimeMillis())));
        } catch (IllegalArgumentException e) {
            rejectLater(orderId, e.getMessage());
        }
        return orderId;
    }

    @Override
    public long placeMarketOrder(String symbol, Side side, long quantity) {
        long orderId = nextOrderId();
        String traderId = traderId();
        if (traderId == null) {
            rejectLater(orderId, "not connected");
            return orderId;
        }
        try {
            send(signed(new MarketOrder(orderId, traderId, symbol, side, quantity, System.currentTimeMillis())));
        } catch (IllegalArgumentException e) {
            rejectLater(orderId, e.getMessage());
        }
        return orderId;
    }

    @Override
    public void cancelOrder(String symbol, long orderId) {
        send(new CancelOrderRequest(symbol, orderId));
    }

    @Override
    public void addTradeListener(TradeListener listener) {
        tradeListeners.add(listener);
    }

    @Override
    public void addQuoteListener(QuoteListener listener) {
        quoteListeners.add(listener);
    }

    @Override
    public void addBookListener(BookListener listener) {
        bookListeners.add(listener);
    }

    @Override
    public void addOrderAckListener(Consumer<OrderAck> listener) {
        ackListeners.add(listener);
    }

    @Override
    public String description() {
        String fingerprint = serverFingerprint;
        return "Exchange " + host + ":" + port
                + (fingerprint == null ? "" : "  ·  encrypted sign-in, server key " + fingerprint.substring(0, 9));
    }

    public boolean isConnected() {
        return login != null && !closed && socket != null && !socket.isClosed();
    }

    @Override
    public void close() {
        closed = true;
        writer.shutdownNow();
        Socket s = socket;
        if (s != null) {
            try {
                s.close();
            } catch (IOException e) {
                LOG.debug("Closing gateway socket", e);
            }
        }
    }

    // ---- internals ----

    private String traderId() {
        LoginResponse response = login;
        return response == null || closed ? null : response.traderId();
    }

    private long nextOrderId() {
        return orderIdPrefix | (orderSequence.incrementAndGet() & 0xFF_FFFFL);
    }

    private PlaceOrderRequest signed(Order order) {
        return new PlaceOrderRequest(order, OrderSignatures.sign(order, keys.getPrivate()));
    }

    /** Queues a message for the writer thread. */
    private void send(Message message) {
        if (closed) {
            return;
        }
        writer.execute(() -> {
            try {
                ObjectOutputStream output = out;
                output.writeObject(message);
                output.reset(); // or a re-sent object would arrive in its first-sent state
                output.flush();
            } catch (IOException e) {
                LOG.warn("Lost connection to the exchange while sending: {}", e.toString());
                close();
            }
        });
    }

    /** Reports a locally refused order the same way the server would: an ack on a gateway thread. */
    private void rejectLater(long orderId, String reason) {
        OrderAck ack = new OrderAck(orderId, false, reason);
        if (closed) {
            ackListeners.forEach(listener -> listener.accept(ack));
        } else {
            writer.execute(() -> deliver(ackListeners, listener -> listener.accept(ack)));
        }
    }

    private void readLoop(ObjectInputStream input) {
        try {
            while (!closed) {
                Object message = input.readObject();
                switch (message) {
                    case TradeEvent e -> deliver(tradeListeners, listener -> listener.onTrade(e.trade()));
                    case QuoteEvent e -> deliver(quoteListeners, listener -> listener.onQuote(e.quote()));
                    case BookEvent e -> deliver(bookListeners, listener -> listener.onBook(e.book()));
                    case OrderAck ack -> deliver(ackListeners, listener -> listener.accept(ack));
                    default -> LOG.debug("Ignoring {}", message.getClass().getSimpleName());
                }
            }
        } catch (EOFException | SocketException e) {
            if (!closed) {
                LOG.warn("Exchange closed the connection");
            }
        } catch (IOException | ClassNotFoundException e) {
            LOG.warn("Exchange connection failed: {}", e.toString());
        } finally {
            close();
        }
    }

    /** One broken listener must not stop the others or the reader thread. */
    private static <L> void deliver(List<L> listeners, Consumer<L> call) {
        for (L listener : listeners) {
            try {
                call.accept(listener);
            } catch (RuntimeException e) {
                LOG.warn("Gateway listener failed", e);
            }
        }
    }
}
