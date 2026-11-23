package com.tradecore.common.marketdata;

import com.tradecore.common.model.Quote;

/** Observer for top-of-book quotes; register with a lambda. */
@FunctionalInterface
public interface QuoteListener {
    void onQuote(Quote quote);
}
