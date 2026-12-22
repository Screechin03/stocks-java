package com.stocks.options.market;

import java.util.OptionalLong;

/** The price of an underlying, in paise. Empty when we don't know a recent one: then nothing can be priced. */
public interface Spot {

    OptionalLong last(String underlying);
}
