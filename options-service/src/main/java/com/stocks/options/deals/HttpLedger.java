package com.stocks.options.deals;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Map;

@Component
class HttpLedger implements Ledger {

    private record Paid(int holders) {
    }

    private final RestClient ledger;

    HttpLedger(RestClient.Builder builder, @Value("${exchange.ledger}") String url) {
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(1)).build());
        factory.setReadTimeout(Duration.ofSeconds(3));
        this.ledger = builder.clone().requestFactory(factory).baseUrl(url).build();
    }

    @Override
    public void exchange(String reference, String owner, String gives, long givesAmount, String gets, long getsAmount) {
        try {
            ledger.post().uri("/api/exchanges")
                    .body(Map.of("reference", reference, "owner", owner, "gives", gives, "givesAmount", givesAmount,
                            "gets", gets, "getsAmount", getsAmount))
                    .retrieve().toBodilessEntity();
        } catch (HttpClientErrorException.UnprocessableContent e) {
            throw new Refused(gives.equals("INR") ? "not enough free cash" : "you don't have that many");
        }
    }

    @Override
    public int redeem(String asset, long paisePerPiece) {
        return ledger.post().uri("/api/redemptions").body(Map.of("asset", asset, "paisePerPiece", paisePerPiece))
                .retrieve().body(Paid.class).holders();
    }
}
