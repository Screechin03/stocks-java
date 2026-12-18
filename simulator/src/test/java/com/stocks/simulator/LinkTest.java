package com.stocks.simulator;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.*;

class LinkTest {

    @ParameterizedTest
    @CsvSource({
            "https://finance.yahoo.com/quote/%5ENSEI/, ^NSEI",
            "https://in.finance.yahoo.com/quote/^NSEBANK?p=^NSEBANK, ^NSEBANK",
            "https://finance.yahoo.com/quote/SBIN.NS/history/, SBIN.NS",
            "https://www.google.com/finance/quote/NIFTY_50:INDEXNSE?hl=en, ^NSEI",
            "https://www.google.com/finance/quote/SBIN:NSE, SBIN.NS",
            "https://www.tradingview.com/symbols/NSE-NIFTY/, ^NSEI",
            "https://in.tradingview.com/symbols/BSE-SENSEX/, ^BSESN",
            "https://in.tradingview.com/chart/abc123/?symbol=NSE%3ABANKNIFTY, ^NSEBANK",
            "https://www.nseindia.com/get-quotes/equity?symbol=INFY, INFY.NS",
            "https://kite.zerodha.com/markets/chart/web/tvc/INDICES/NIFTY%2050/256265, ^NSEI",
            "https://kite.zerodha.com/markets/ext/chart/web/tvc/NSE/SBIN/779521, SBIN.NS",
            "https://groww.in/indices/nifty, ^NSEI",
            "https://groww.in/indices/sp-bse-sensex, ^BSESN",
            "nifty 50, ^NSEI",
            "^GSPC, ^GSPC",
            "sbin.ns, SBIN.NS"})
    void understandsTheUsualPages(String pasted, String ticker) {
        assertEquals(ticker, Link.ticker(pasted).orElseThrow());
    }

    /** Nothing here may reach the network, whatever it looks like. */
    @ParameterizedTest
    @ValueSource(strings = {
            "http://localhost:8083/api/accounts/bot-maker",
            "http://169.254.169.254/latest/meta-data/",
            "https://finance.yahoo.com.evil.in/quote/%5ENSEI/",
            "https://evil-google.com/finance/quote/SBIN:NSE",
            "https://finance.yahoo.com/quote/..%2F..%2Fadmin/",
            "https://finance.yahoo.com/",
            "file:///etc/passwd",
            "https://groww.in/indices/some-new-index",
            "https://[broken",
            "hello", "a.b/../c", ""})
    void refusesEverythingElse(String pasted) {
        assertTrue(Link.ticker(pasted).isEmpty());
    }

    @Test
    void symbolsAreShortAndReadable() {
        assertEquals("NIFTY50", Listings.symbolFor("^NSEI"));
        assertEquals("CNXIT", Listings.symbolFor("^CNXIT"));
        assertEquals("MM.NS", Listings.symbolFor("M&M.NS"));
        assertEquals(16, Listings.symbolFor("AVERYLONGTICKERNAME.NS").length());
    }
}
