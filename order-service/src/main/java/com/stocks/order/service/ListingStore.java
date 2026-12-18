package com.stocks.order.service;

import com.stocks.order.domain.Instrument;

import java.util.List;

/** Instruments that were added at runtime. */
public interface ListingStore {

    List<Instrument> all();

    /** Inserts, or updates name and band. @return false if the symbol or the source already belongs to another listing */
    boolean save(Instrument instrument);
}
