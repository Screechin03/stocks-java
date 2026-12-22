package com.stocks.agent.research;

import com.stocks.agent.exchange.Exchange;

/** Lets tests in other packages reach the desk's package-private slicing. */
public final class Probe {

    private Probe() {
    }

    public static Finding.Slice seen(Exchange.Backtest b) {
        return Desk.seen(b);
    }

    public static Finding.Slice unseen(Exchange.Backtest b) {
        return Desk.unseen(b);
    }
}
