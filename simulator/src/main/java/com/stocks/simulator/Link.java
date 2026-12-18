package com.stocks.simulator;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Understands what a pasted link is ABOUT, and turns it into the ticker our price source uses.
 *
 * The link itself is never opened. If our server fetched whatever address a user types in, they could point it at
 * http://localhost:8083/api/accounts/bot-maker or at a cloud provider's secrets page, and read things from inside our
 * network. This attack is called SSRF, server-side request forgery. So: take the name out of the link, check that it
 * looks like a ticker, and ask OUR source about it, at an address that only we choose.
 */
final class Link {

    private static final Pattern TICKER = Pattern.compile("\\^?[A-Z0-9][A-Z0-9.&-]{0,20}");
    private static final Pattern YAHOO = Pattern.compile("/(?:quote|chart)/([^/]+)");
    private static final Pattern GOOGLE = Pattern.compile("/finance/(?:beta/)?quote/([^/:]+):([^/]+)");
    private static final Pattern TRADINGVIEW = Pattern.compile("/symbols/([A-Z]+)-([^/]+)");
    private static final Pattern TRADINGVIEW_CHART = Pattern.compile("(?:^|&)symbol=([A-Z]+):([^&]+)");
    private static final Pattern KITE = Pattern.compile("/tvc/([A-Z]+)/([^/]+)");
    private static final Pattern NSE = Pattern.compile("(?:^|&)symbol=([^&]+)");
    private static final Pattern GROWW = Pattern.compile("/indices/([^/]+)");

    /** What people and websites call an index (letters and digits only) → Yahoo's name for it. */
    private static final Map<String, String> INDICES = Map.ofEntries(
            Map.entry("NIFTY", "^NSEI"), Map.entry("NIFTY50", "^NSEI"), Map.entry("NSEI", "^NSEI"),
            Map.entry("SENSEX", "^BSESN"), Map.entry("SPBSESENSEX", "^BSESN"), Map.entry("BSESENSEX", "^BSESN"), Map.entry("BSESN", "^BSESN"),
            Map.entry("BANKNIFTY", "^NSEBANK"), Map.entry("NIFTYBANK", "^NSEBANK"), Map.entry("NSEBANK", "^NSEBANK"),
            Map.entry("NIFTYIT", "^CNXIT"), Map.entry("CNXIT", "^CNXIT"),
            Map.entry("NIFTYAUTO", "^CNXAUTO"), Map.entry("CNXAUTO", "^CNXAUTO"),
            Map.entry("NIFTYPHARMA", "^CNXPHARMA"), Map.entry("CNXPHARMA", "^CNXPHARMA"),
            Map.entry("NIFTYFMCG", "^CNXFMCG"), Map.entry("CNXFMCG", "^CNXFMCG"),
            Map.entry("SP500", "^GSPC"), Map.entry("SPX", "^GSPC"), Map.entry("INX", "^GSPC"), Map.entry("GSPC", "^GSPC"),
            Map.entry("DOWJONES", "^DJI"), Map.entry("DJI", "^DJI"), Map.entry("NASDAQ", "^IXIC"), Map.entry("IXIC", "^IXIC"),
            Map.entry("NASDAQ100", "^NDX"), Map.entry("NDX", "^NDX"), Map.entry("FTSE100", "^FTSE"), Map.entry("UKX", "^FTSE"),
            Map.entry("NIKKEI225", "^N225"), Map.entry("NI225", "^N225"), Map.entry("DAX", "^GDAXI"), Map.entry("HANGSENG", "^HSI"), Map.entry("HSI", "^HSI"));

    private Link() {
    }

    /** A link to a page about one index or share, or just its name ("NIFTY 50", "SBIN.NS"). */
    static Optional<String> ticker(String pasted) {
        String text = pasted.trim();
        Optional<String> found = text.matches("(?i)https?://.*") ? fromUrl(text) : named(text, text.contains(".") ? "" : null);
        return found.filter(t -> TICKER.matcher(t).matches());
    }

    private static Optional<String> fromUrl(String text) {
        URI url;
        try {
            url = URI.create(text.replace(" ", "%20").replace("^", "%5E"));
        } catch (IllegalArgumentException broken) {
            return Optional.empty();
        }
        if (url.getHost() == null || url.getPath() == null) return Optional.empty();
        String host = url.getHost().toLowerCase(Locale.ROOT);
        String path = url.getPath();                                    // already decoded: %5E is ^ again
        String query = url.getRawQuery() == null ? "" : decode(url.getRawQuery());

        if (on(host, "finance.yahoo.com")) return first(YAHOO, path).map(m -> m.group(1).toUpperCase(Locale.ROOT));
        if (on(host, "google.com")) return first(GOOGLE, path).flatMap(m -> named(m.group(1), m.group(2)));
        if (on(host, "tradingview.com")) {
            return first(TRADINGVIEW, path).or(() -> first(TRADINGVIEW_CHART, query)).flatMap(m -> named(m.group(2), m.group(1)));
        }
        if (on(host, "kite.zerodha.com")) return first(KITE, path).flatMap(m -> named(m.group(2), m.group(1)));
        if (on(host, "nseindia.com")) return first(NSE, query).flatMap(m -> named(m.group(1), "NSE"));
        if (on(host, "groww.in")) return first(GROWW, path).flatMap(m -> named(m.group(1), null));
        return Optional.empty();
    }

    /** @param exchange NSE, BSE..., "" if the name already says it (SBIN.NS), null if unknown */
    private static Optional<String> named(String name, String exchange) {
        String upper = name.trim().toUpperCase(Locale.ROOT);
        String index = INDICES.get(upper.replaceAll("[^A-Z0-9]", ""));
        if (index != null) return Optional.of(index);
        if (upper.startsWith("^") || "".equals(exchange)) return Optional.of(upper);
        if (exchange == null) return Optional.empty();
        return switch (exchange.toUpperCase(Locale.ROOT)) {
            case "NSE" -> Optional.of(upper + ".NS");
            case "BSE", "BOM" -> Optional.of(upper + ".BO");
            default -> Optional.empty();
        };
    }

    /** "evil-google.com" and "google.com.evil.in" are not google.com. */
    private static boolean on(String host, String site) {
        return host.equals(site) || host.endsWith("." + site);
    }

    private static Optional<Matcher> first(Pattern pattern, String in) {
        Matcher m = pattern.matcher(in);
        return m.find() ? Optional.of(m) : Optional.empty();
    }

    private static String decode(String s) {
        try {
            return URLDecoder.decode(s, StandardCharsets.UTF_8);
        } catch (IllegalArgumentException broken) {
            return "";
        }
    }
}
