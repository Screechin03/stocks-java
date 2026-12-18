package com.stocks.simulator;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.http.HttpClient;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Yahoo Finance's chart endpoint: free, no key, knows Indian and foreign indices. It is NOT an official API: there is
 * no promise about speed, delay or tomorrow. Good for practice, never for real money.
 *
 * This class is an ANTI-CORRUPTION LAYER: Yahoo's names and shapes stop here. The rest of the code sees a Reference.
 */
@Component
class YahooPrices implements PriceSource {

    private record Answer(Chart chart) {
    }

    private record Chart(List<Result> result) {
    }

    private record Result(Meta meta, Indicators indicators) {
    }

    private record Meta(String currency, String symbol, String instrumentType, String shortName, BigDecimal regularMarketPrice,
                        BigDecimal chartPreviousClose, long regularMarketTime, Periods currentTradingPeriod) {
    }

    private record Periods(Period regular) {
    }

    private record Period(long start, long end) {
    }

    private record Indicators(List<Prices> quote) {
    }

    private record Prices(List<BigDecimal> close) {
    }

    private final RestClient yahoo;

    YahooPrices(RestClient.Builder builder, @Value("${feed.url}") String url) {
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build());
        factory.setReadTimeout(Duration.ofSeconds(5));
        this.yahoo = builder.clone().requestFactory(factory).baseUrl(url).defaultHeader("User-Agent", "Mozilla/5.0").build();
    }

    @Override
    public Optional<Reference> look(String ticker) {
        Answer answer;
        try {
            answer = yahoo.get().uri("/v8/finance/chart/{t}?interval=1m&range=1d", ticker).retrieve().body(Answer.class);
        } catch (HttpClientErrorException.NotFound unknown) {
            return Optional.empty();
        } catch (RestClientException e) { // timeout, 429, 5xx, or a page that isn't JSON
            throw new SourceUnavailable("Yahoo Finance did not answer", e);
        }
        if (answer == null || answer.chart() == null || answer.chart().result() == null || answer.chart().result().isEmpty()) {
            return Optional.empty();
        }
        Result r = answer.chart().result().getFirst();
        Meta m = r.meta();
        if (m.regularMarketPrice() == null || m.currentTradingPeriod() == null) return Optional.empty();
        String name = m.shortName() == null ? m.symbol() : m.shortName().strip();
        if (!"INDEX".equals(m.instrumentType()) && !"INR".equals(m.currency())) {
            throw new Unsuitable(name + " is priced in " + m.currency() + ". Indices from anywhere work, shares must be from NSE or BSE.");
        }
        List<BigDecimal> closes = r.indicators() == null || r.indicators().quote() == null || r.indicators().quote().isEmpty()
                || r.indicators().quote().getFirst().close() == null ? List.of() : r.indicators().quote().getFirst().close();
        long price = paise(m.regularMarketPrice());
        return Optional.of(new Reference(ticker, name.length() > 80 ? name.substring(0, 80) : name, price,
                m.chartPreviousClose() == null ? price : paise(m.chartPreviousClose()), Instant.ofEpochSecond(m.regularMarketTime()),
                Instant.ofEpochSecond(m.currentTradingPeriod().regular().start()),
                Instant.ofEpochSecond(m.currentTradingPeriod().regular().end()),
                closes.stream().filter(Objects::nonNull).map(YahooPrices::paise).toList())); // minutes without a trade are null
    }

    private static long paise(BigDecimal price) {
        return price.movePointRight(2).setScale(0, RoundingMode.HALF_UP).longValueExact();
    }
}
