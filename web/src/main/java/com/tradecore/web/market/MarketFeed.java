package com.tradecore.web.market;

import com.tradecore.common.gateway.SocketExchangeGateway;
import com.tradecore.common.model.BookSnapshot;
import com.tradecore.common.model.Quote;
import com.tradecore.web.TradeCoreProperties;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Live quotes and order books from the exchange server. Logs in as a trader
 * that only listens, and reconnects every few seconds if the server is down or
 * restarts, so the web app can start before or after the exchange.
 *
 * <p>Gateway callbacks run on the gateway's reader thread; the maps here are
 * concurrent, so request threads can read them at any time.
 */
@Component
public class MarketFeed {

    private static final Logger LOG = LoggerFactory.getLogger(MarketFeed.class);
    private static final long RECONNECT_SECONDS = 3;

    private final TradeCoreProperties.Exchange settings;
    private final Map<String, Quote> quotes = new ConcurrentHashMap<>();
    private final Map<String, BookSnapshot> books = new ConcurrentHashMap<>();
    private volatile List<String> symbols = List.of();
    private volatile SocketExchangeGateway gateway;
    private volatile boolean warnedOffline;
    private ScheduledExecutorService reconnector;

    public MarketFeed(TradeCoreProperties properties) {
        this.settings = properties.exchange();
    }

    @PostConstruct
    void start() {
        if (!settings.enabled()) {
            LOG.info("Exchange feed disabled (tradecore.exchange.enabled=false)");
            return;
        }
        reconnector = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "exchange-feed");
            thread.setDaemon(true);
            return thread;
        });
        reconnector.scheduleWithFixedDelay(this::connectIfNeeded, 0, RECONNECT_SECONDS, TimeUnit.SECONDS);
    }

    @PreDestroy
    void stop() {
        if (reconnector != null) {
            reconnector.shutdownNow();
        }
        SocketExchangeGateway current = gateway;
        if (current != null) {
            current.close();
        }
    }

    private void connectIfNeeded() {
        SocketExchangeGateway current = gateway;
        if (current != null && current.isConnected()) {
            return;
        }
        if (current != null) {
            current.close();
            LOG.warn("Lost the exchange feed; reconnecting");
        }
        SocketExchangeGateway next = new SocketExchangeGateway(settings.host(), settings.port());
        next.addQuoteListener(this::onQuote);
        next.addBookListener(this::onBook);
        try {
            next.connect(settings.user(), settings.password().toCharArray());
            symbols = next.symbols();
            gateway = next;
            warnedOffline = false;
            LOG.info("Watching the exchange at {}:{} ({})", settings.host(), settings.port(), symbols);
        } catch (IOException e) {
            next.close();
            gateway = null;
            if (!warnedOffline) {
                warnedOffline = true;
                LOG.warn("Exchange {}:{} not reachable ({}); retrying every {} s", settings.host(),
                        settings.port(), e.getMessage(), RECONNECT_SECONDS);
            }
        }
    }

    void onQuote(Quote quote) {
        quotes.put(quote.symbol(), quote);
    }

    void onBook(BookSnapshot book) {
        books.put(book.symbol(), book);
    }

    /** Tests only: pretend the exchange listed these symbols. */
    void setSymbols(List<String> listed) {
        symbols = List.copyOf(listed);
    }

    public boolean connected() {
        SocketExchangeGateway current = gateway;
        return current != null && current.isConnected();
    }

    public String address() {
        return settings.host() + ":" + settings.port();
    }

    /** Listed symbols in the exchange's display order; empty until the first login. */
    public List<String> symbols() {
        return symbols;
    }

    public Optional<Quote> quote(String symbol) {
        return Optional.ofNullable(quotes.get(symbol));
    }

    public Optional<BookSnapshot> book(String symbol) {
        return Optional.ofNullable(books.get(symbol));
    }
}
