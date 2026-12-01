package com.tradecore.common.marketdata;

import com.tradecore.common.model.BookSnapshot;

/** Observer for order book depth snapshots; register with a lambda. */
@FunctionalInterface
public interface BookListener {
    void onBook(BookSnapshot book);
}
