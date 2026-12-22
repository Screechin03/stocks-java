package com.stocks.agent.exchange;

import com.stocks.agent.research.Probe;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/** Answers recorded from the running exchange (src/test/resources/live): the agents read the real shapes. */
class ExchangeTest {

    private final RestClient.Builder builder = RestClient.builder();
    private final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
    private final Exchange exchange = new Exchange(builder, "http://gateway");

    private static String live(String name) throws IOException {
        return new ClassPathResource("live/" + name).getContentAsString(StandardCharsets.UTF_8);
    }

    @Test
    void readsARealBacktestAndSendsTheUsersToken() throws IOException {
        server.expect(requestTo("http://gateway/api/backtests")).andExpect(method(HttpMethod.POST))
                .andExpect(header("Authorization", "Bearer user-token"))
                .andExpect(content().json("{\"symbol\":\"TCS\",\"period\":\"ONE_MONTH\",\"budgetPaise\":10000000,\"rule\":{\"type\":\"CROSSOVER\",\"fast\":10,\"slow\":50}}"))
                .andRespond(withSuccess(live("backtest.json"), MediaType.APPLICATION_JSON));

        Exchange.Backtest b = exchange.backtest("user-token", "TCS", "ONE_MONTH", Map.of("type", "CROSSOVER", "fast", 10, "slow", 50), 1_00_000_00);

        assertThat(b.course().time()).hasSizeGreaterThan(100);
        assertThat(b.course().worth()).hasSameSizeAs(b.course().time());
        assertThat(b.parts()).hasSize(2);
        assertThat(b.parts().get(1).from()).isEqualTo(b.course().time()[b.course().time().length * 7 / 10]);
        var seen = Probe.seen(b);
        var unseen = Probe.unseen(b);
        assertThat(seen.to()).isEqualTo(unseen.from());
        assertThat(seen.worst()).isBetween(0.0, 1.0);
        server.verify();
    }

    @Test
    void readsDialsCandlesAndInstruments() throws IOException {
        server.expect(requestTo("http://gateway/api/sandbox/TCS/dials")).andRespond(withSuccess(live("dials.json"), MediaType.APPLICATION_JSON));
        server.expect(requestTo("http://gateway/api/market/TCS/candles?seconds=5&limit=3")).andRespond(withSuccess(live("candles.json"), MediaType.APPLICATION_JSON));
        server.expect(requestTo("http://gateway/api/instruments")).andRespond(withSuccess(live("instruments.json"), MediaType.APPLICATION_JSON));

        assertThat(exchange.dials("t", "TCS").dials()).isEqualTo(Exchange.Dials.NORMAL);
        assertThat(exchange.candles("TCS", 5, 3)).isNotEmpty().allSatisfy(c -> assertThat(c.close()).isPositive());
        var all = exchange.instruments();
        assertThat(all).filteredOn(Exchange.Instrument::ours).extracting(Exchange.Instrument::symbol).contains("TCS", "INFY", "RELIANCE", "HDFCBANK");
        assertThat(all).filteredOn(i -> !i.ours()).extracting(Exchange.Instrument::symbol).contains("NIFTY50");
    }
}
