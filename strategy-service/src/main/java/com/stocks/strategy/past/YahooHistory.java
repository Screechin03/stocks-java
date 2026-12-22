package com.stocks.strategy.past;

import com.stocks.strategy.Bar;
import com.stocks.strategy.past.PastPrices.NoPrices;
import com.stocks.strategy.past.PastPrices.Period;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * Yahoo Finance's chart endpoint, as in the simulator: free, unofficial, without any promise. Its prices are corrected
 * for share splits (or a 1:2 split would look like a crash to every rule), but not for dividends.
 */
@Component
class YahooHistory implements PastPrices.Source {

    private record Answer(Chart chart) {
    }

    private record Chart(List<Result> result) {
    }

    private record Result(List<Long> timestamp, Indicators indicators) {
    }

    private record Indicators(List<Quote> quote) {
    }

    private record Quote(List<BigDecimal> open, List<BigDecimal> high, List<BigDecimal> low, List<BigDecimal> close) {
    }

    private final RestClient yahoo;

    YahooHistory(RestClient.Builder builder, @Value("${past.url}") String url) {
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build());
        factory.setReadTimeout(Duration.ofSeconds(8));
        this.yahoo = builder.clone().requestFactory(factory).baseUrl(url).defaultHeader("User-Agent", "Mozilla/5.0").build();
    }

    @Override
    public List<Bar> load(String ticker, Period period) {
        Answer answer;
        try {
            answer = yahoo.get().uri("/v8/finance/chart/{t}?interval={i}&range={r}", ticker, period.interval, period.range)
                    .retrieve().body(Answer.class);
        } catch (RestClientException e) {
            throw new NoPrices("The source of past prices doesn't answer right now. Try again in a minute.", e);
        }
        if (answer == null || answer.chart() == null || answer.chart().result() == null || answer.chart().result().isEmpty()
                || answer.chart().result().getFirst().timestamp() == null) {
            throw new NoPrices("There are no past prices for this one.", null);
        }
        Result r = answer.chart().result().getFirst();
        Quote q = r.indicators().quote().getFirst();
        List<Bar> bars = new ArrayList<>();
        for (int i = 0; i < r.timestamp().size(); i++) {
            BigDecimal open = q.open().get(i), high = q.high().get(i), low = q.low().get(i), close = q.close().get(i);
            if (open == null || high == null || low == null || close == null) continue; // nothing was traded
            bars.add(new Bar(r.timestamp().get(i), paise(open), paise(high), paise(low), paise(close)));
        }
        return bars;
    }

    private static long paise(BigDecimal price) {
        return price.movePointRight(2).setScale(0, RoundingMode.HALF_UP).longValueExact();
    }
}
