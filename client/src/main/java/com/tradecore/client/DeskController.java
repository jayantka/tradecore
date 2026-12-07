package com.tradecore.client;

import com.tradecore.common.gateway.ExchangeGateway;
import com.tradecore.bots.live.BotStats;
import com.tradecore.client.model.MarketState;
import com.tradecore.client.model.MyOrders;
import com.tradecore.common.accounting.Portfolio;
import com.tradecore.client.ui.Edt;
import com.tradecore.client.ui.TradingDesk;
import com.tradecore.client.ui.TradingDesk.Tone;
import com.tradecore.client.ui.OrderActions;
import com.tradecore.common.model.BookSnapshot;
import com.tradecore.common.model.Prices;
import com.tradecore.common.model.Quote;
import com.tradecore.common.model.Side;
import com.tradecore.common.model.Trade;
import com.tradecore.common.protocol.OrderAck;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Supplier;
import javax.swing.Timer;

/**
 * Connects the gateway to the models and the desk. Gateway events are moved to
 * the Swing thread, applied to the models, and the desk redraws at most five
 * times a second.
 */
public final class DeskController implements OrderActions {

    private static final int REFRESH_MILLIS = 200;

    private final ExchangeGateway gateway;
    private final MarketState market = new MarketState();
    private final Portfolio portfolio;
    private final MyOrders orders = new MyOrders();
    private final Supplier<List<BotStats>> bots;
    private final Timer refreshTimer = new Timer(REFRESH_MILLIS, e -> refreshIfDirty());
    private String traderId;
    private TradingDesk desk;
    private boolean dirty = true;

    /** Registers listeners; call before {@link ExchangeGateway#connect}. */
    public DeskController(ExchangeGateway gateway, long startingCashCents, Supplier<List<BotStats>> bots) {
        this(gateway, startingCashCents, Map.of(), bots);
    }

    /**
     * @param startingShares shares the trader already holds (the exchange's
     *                       balances at login), shown as positions from the start
     */
    public DeskController(ExchangeGateway gateway, long startingCashCents, Map<String, Long> startingShares,
            Supplier<List<BotStats>> bots) {
        this.gateway = gateway;
        this.bots = bots;
        this.portfolio = new Portfolio(startingCashCents);
        startingShares.forEach((symbol, quantity) -> {
            if (quantity > 0) {
                portfolio.addStartingShares(symbol, quantity);
            }
        });
        Consumer<Trade> trades = Edt.onEdt(this::onTrade);
        Consumer<Quote> quotes = Edt.onEdt(quote -> {
            market.onQuote(quote);
            portfolio.mark(quote.symbol(), quote.lastPriceCents());
            dirty = true;
        });
        Consumer<BookSnapshot> books = Edt.onEdt(book -> {
            market.onBook(book);
            dirty = true;
        });
        gateway.addTradeListener(trades::accept);
        gateway.addQuoteListener(quotes::accept);
        gateway.addBookListener(books::accept);
        gateway.addOrderAckListener(Edt.onEdt(this::onAck));
    }

    /** Builds the desk once logged in. Swing thread only. */
    public TradingDesk createDesk(String traderId) {
        this.traderId = traderId;
        desk = new TradingDesk(gateway.symbols(), traderId, market, portfolio, orders, this, this::cancel, bots);
        desk.setConnection("Connected as " + traderId + "  ·  " + gateway.description());
        refreshTimer.start();
        return desk;
    }

    public void shutdown() {
        refreshTimer.stop();
        gateway.close();
    }

    @Override
    public void submitOrder(Side side, boolean marketOrder, long quantity, long limitPriceCents) {
        String symbol = desk.selectedSymbol();
        long orderId = marketOrder
                ? gateway.placeMarketOrder(symbol, side, quantity)
                : gateway.placeLimitOrder(symbol, side, quantity, limitPriceCents);
        orders.placed(orderId, symbol, side, marketOrder, quantity, limitPriceCents);
        desk.showStatus("Sent " + side + " " + quantity + " " + symbol
                + (marketOrder ? " at market" : " @ " + Prices.format(limitPriceCents)), Tone.INFO);
        dirty = true;
    }

    private void cancel(long orderId) {
        MyOrders.Row row = orders.rows().stream().filter(r -> r.orderId() == orderId).findFirst().orElse(null);
        if (row != null && orders.cancelRequested(orderId)) {
            gateway.cancelOrder(row.symbol(), orderId);
            desk.showStatus("Cancelling order " + orderId, Tone.INFO);
            dirty = true;
        }
    }

    private void onTrade(Trade trade) {
        market.onTrade(trade);
        portfolio.mark(trade.symbol(), trade.priceCents());
        if (traderId != null) {
            applyIfMine(trade, Side.BUY, trade.buyerId());
            applyIfMine(trade, Side.SELL, trade.sellerId());
        }
        dirty = true;
    }

    private void applyIfMine(Trade trade, Side side, String party) {
        if (!traderId.equals(party)) {
            return;
        }
        portfolio.applyFill(trade.symbol(), side, trade.quantity(), trade.priceCents());
        orders.onTrade(trade, traderId);
        if (desk != null) {
            desk.showStatus("Filled: " + side + " " + trade.quantity() + " " + trade.symbol() + " @ "
                    + Prices.format(trade.priceCents()), Tone.GOOD);
        }
    }

    private void onAck(OrderAck ack) {
        String message = orders.onAck(ack);
        if (message != null && desk != null) {
            desk.showStatus(message, ack.accepted() ? Tone.INFO : Tone.BAD);
        }
        dirty = true;
    }

    private void refreshIfDirty() {
        if (dirty && desk != null) {
            dirty = false;
            desk.refresh();
        }
    }
}
