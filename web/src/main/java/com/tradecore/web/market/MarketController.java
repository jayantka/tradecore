package com.tradecore.web.market;

import com.tradecore.common.model.BookSnapshot;
import com.tradecore.web.market.MarketService.Candle;
import com.tradecore.web.market.MarketService.QuoteView;
import com.tradecore.web.market.TradeStore.TradeRow;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Market data as JSON. All prices are integer cents. */
@RestController
@RequestMapping("/api")
public class MarketController {

    private final MarketService market;

    public MarketController(MarketService market) {
        this.market = market;
    }

    @GetMapping("/symbols")
    public List<String> symbols() {
        return market.symbols();
    }

    @GetMapping("/quotes")
    public List<QuoteView> quotes() {
        return market.quotes();
    }

    @GetMapping("/quotes/{symbol}")
    public ResponseEntity<QuoteView> quote(@PathVariable("symbol") String symbol) {
        return ResponseEntity.of(market.quote(symbol));
    }

    @GetMapping("/book/{symbol}")
    public ResponseEntity<BookSnapshot> book(@PathVariable("symbol") String symbol) {
        return ResponseEntity.of(market.book(symbol));
    }

    @GetMapping("/trades")
    public List<TradeRow> trades(@RequestParam(name = "symbol", required = false) String symbol,
            @RequestParam(name = "limit", defaultValue = "50") int limit) {
        return market.recentTrades(symbol, limit);
    }

    @GetMapping("/candles/{symbol}")
    public List<Candle> candles(@PathVariable("symbol") String symbol,
            @RequestParam(name = "seconds", defaultValue = "5") int seconds,
            @RequestParam(name = "count", defaultValue = "60") int count) {
        return market.candles(symbol, seconds, count);
    }
}
