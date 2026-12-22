package com.stocks.order.ledger;

import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.function.Supplier;

/**
 * Calls ledger-service over HTTP with Spring's RestClient. Two layers of protection:
 *
 * TIMEOUT: without one, a hung ledger makes every order request hang, Tomcat's 200 threads fill up, and
 * order-service goes down too: one slow service took out another (a "cascading failure").
 *
 * CIRCUIT BREAKER: with only the timeout, a dead ledger still costs every caller 2 s, and we keep hammering a service
 * that is trying to recover. After enough failures the breaker OPENS: calls fail instantly without touching the
 * network. After a pause it lets a few probes through (HALF_OPEN) and closes again if they succeed.
 */
@Component
public class HttpLedgerClient implements LedgerClient {

    private final RestClient http;
    private final CircuitBreaker breaker;

    public HttpLedgerClient(RestClient.Builder builder, @Value("${ledger.base-url}") String baseUrl,
                            CircuitBreaker ledgerBreaker) {
        HttpClient jdk = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(1)).build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(jdk);
        factory.setReadTimeout(Duration.ofSeconds(2));
        this.http = builder.baseUrl(baseUrl).requestFactory(factory).build();
        this.breaker = ledgerBreaker;
    }

    /** "Insufficient funds" is a normal ANSWER, not a failure: it must not push the breaker towards open. */
    @Override
    public HoldOutcome placeHold(HoldRequest request) {
        return guarded(() -> http.post().uri("/api/holds").body(request).exchange((req, res) -> {
            int status = res.getStatusCode().value();
            if (status == 200 || status == 201) return HoldOutcome.HELD;
            if (status == 422) return refusal(res.bodyTo(Refusal.class));
            throw new LedgerUnavailableException("ledger answered HTTP " + status, null);
        }));
    }

    /** The only part of the ledger's error body that is meant for programs. */
    private record Refusal(String code) {
    }

    private static HoldOutcome refusal(Refusal body) {
        return body == null || body.code() == null ? HoldOutcome.INSUFFICIENT_FUNDS : HoldOutcome.valueOf(body.code());
    }

    @Override
    public void releaseHold(long orderId) {
        guarded(() -> http.delete().uri("/api/holds/{id}", orderId).retrieve().toBodilessEntity());
    }

    private <T> T guarded(Supplier<T> call) {
        try {
            return breaker.executeSupplier(call);
        } catch (CallNotPermittedException e) {
            throw new LedgerUnavailableException("circuit breaker is open", e);
        } catch (RestClientException e) { // connection refused, timeout, 5xx...
            throw new LedgerUnavailableException("ledger unreachable: " + e.getMessage(), e);
        }
    }
}
