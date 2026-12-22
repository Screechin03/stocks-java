package com.stocks.contracts;

/**
 * A message on the "shorts" topic: what one trader has borrowed of one stock, as it is NOW.
 *
 * It carries the state, not the change ("10 borrowed", not "3 more"). So a consumer may miss ten of these and only see
 * the last one, and it is right again. That is also why the topic can be compacted.
 *
 * @param openQuantity shares that nobody is buying back yet. 0 = nothing left to watch
 * @param limitPaise   at this price or above, the security no longer covers the risk: buy the shares back
 * @param version      increases with every change; ignore a message that isn't newer than what you know
 */
public record ShortChanged(String trader, String symbol, long openQuantity, long limitPaise, long version) {

    public String key() {
        return trader + "|" + symbol;
    }
}
