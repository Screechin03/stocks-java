package com.stocks.bench;

import org.HdrHistogram.ConcurrentHistogram;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.ListOffsetsResult.ListOffsetsResultInfo;
import org.apache.kafka.clients.admin.OffsetSpec;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.common.TopicPartition;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;
import java.util.concurrent.Callable;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.LockSupport;
import java.util.stream.Collectors;

/**
 * Sends orders to a running exchange like real traders would, faster and faster, and watches where it starts to choke.
 *
 * OPEN LOOP: an order is sent when its time has come, whether or not the earlier ones were answered. Real traders don't
 * wait for each other. A test that does (a "closed loop") slows down together with the system and hides the problem.
 *
 * The end of the line is not "202 Accepted": the order is only accepted then. Behind it three consumers read from
 * Kafka. If one of them is slower than the orders come in, its LAG (messages waiting) grows, and it grows forever. So
 * the highest rate an exchange can do is the highest rate at which no lag grows.
 */
public final class ExchangeLoad {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String[] SYMBOLS = {"RELIANCE", "TCS", "INFY", "HDFCBANK"};
    private static final long[] PRICES = {2500, 3500, 1500, 1650};
    /** Many, because two orders of the same trader wait for each other: both need that trader's cash account. */
    private static final int TRADERS = 1000;
    private static final List<String> GROUPS = List.of("matching-engine", "order-service", "ledger");

    private final HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(3)).build();
    private final String auth;
    private final String ledger;
    private final String orders;
    private final Admin kafka;
    private final List<String> tokens = new CopyOnWriteArrayList<>();

    private ExchangeLoad(Map<String, String> at) {
        this.auth = at.get("auth");
        this.ledger = at.get("ledger");
        this.orders = at.get("orders");
        this.kafka = Admin.create(Map.of("bootstrap.servers", at.get("kafka")));
    }

    /** args: name=url... rates=100,200 seconds=20 out=file.json */
    public static void main(String[] args) throws Exception {
        Map<String, String> at = java.util.Arrays.stream(args).map(a -> a.split("=", 2))
                .collect(Collectors.toMap(a -> a[0], a -> a[1]));
        ExchangeLoad load = new ExchangeLoad(at);
        load.createTraders();
        int seconds = Integer.parseInt(at.get("seconds"));
        load.run(100, 10); // warm up: the first requests meet cold code and empty connection pools
        load.drain();

        System.out.printf("%n%7s %9s %16s %19s   %-34s %s%n", "orders", "accepted", "accepted after", "result visible",
                "slowest stages (p50)", "waiting in Kafka at the end");
        System.out.printf("%7s %9s %16s %19s%n", "per s", "per s", "p50 / p99 ms", "p50 / p99 ms");
        List<Map<String, Object>> steps = new ArrayList<>();
        for (String rate : at.get("rates").split(",")) {
            Map<String, Object> step = load.run(Integer.parseInt(rate), seconds);
            steps.add(step);
            System.out.printf("%7s %9s %7.1f / %6.1f %9.1f / %7.1f   %-34s %s%n", rate, step.get("accepted"), step.get("acceptedP50"),
                    step.get("acceptedP99"), step.get("totalP50"), step.get("totalP99"), step.get("slowest"), step.get("lag"));
            System.out.println("        empty again after " + load.drain() + " ms");
            if (!(boolean) step.get("keepsUp")) break; // faster would only be slower
        }
        JsonNode books = load.get(load.ledger + "/api/reconciliation", load.tokens.getFirst());
        System.out.println("\nbooks after the test: " + books);
        if (at.containsKey("out")) {
            long best = steps.stream().filter(s -> (boolean) s.get("keepsUp")).mapToLong(s -> (int) s.get("accepted")).max().orElse(0);
            Files.writeString(Path.of(at.get("out")), JSON.writerWithDefaultPrettyPrinter().writeValueAsString(
                    Map.of("at", java.time.Instant.now().toString(), "best", best, "booksOk", books.get("ok").asBoolean(), "steps", steps)));
        }
        System.exit(0);
    }

    private void createTraders() throws Exception {
        String run = Long.toString(System.currentTimeMillis(), 36);
        try (ExecutorService pool = Executors.newFixedThreadPool(8)) {
            List<Callable<Void>> all = new ArrayList<>();
            for (int i = 0; i < TRADERS; i++) {
                String name = "load-" + run + "-" + i;
                all.add(() -> {
                    createTrader(name);
                    return null;
                });
            }
            for (Future<Void> f : pool.invokeAll(all)) f.get();
        }
    }

    private void createTrader(String name) throws Exception {
        JsonNode session = post(auth + "/auth/register", Map.of("username", name, "password", "load-test-only"), null);
        String token = session.get("accessToken").asString();
        tokens.add(token);
        post(ledger + "/api/accounts/" + name + "/deposits", Map.of("asset", "INR", "amount", 1_000_000_000_000L, "reference", name), token);
        for (String s : SYMBOLS) {
            post(ledger + "/api/accounts/" + name + "/deposits", Map.of("asset", s, "amount", 10_000_000, "reference", name + s), token);
        }
    }

    private Map<String, Object> run(int perSecond, int seconds) throws Exception {
        ConcurrentHistogram answered = new ConcurrentHistogram(3);
        AtomicInteger accepted = new AtomicInteger();
        AtomicInteger refused = new AtomicInteger();
        SplittableRandom random = new SplittableRandom(perSecond);
        long gap = 1_000_000_000L / perSecond;
        int count = perSecond * seconds;
        long start = System.nanoTime();
        Map<String, Long> halfway = Map.of();
        JsonNode speed;
        Map<String, Long> lag;
        try (ExecutorService senders = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < count; i++) {
                long due = start + i * gap;
                for (long wait; (wait = due - System.nanoTime()) > 0; ) LockSupport.parkNanos(wait);
                int s = random.nextInt(SYMBOLS.length);
                boolean buy = random.nextBoolean();
                // Buyers offer a little more than sellers ask, so most orders trade at once and the books stay small.
                long price = PRICES[s] + (buy ? random.nextInt(0, 4) : -random.nextInt(0, 4));
                String body = JSON.writeValueAsString(Map.of("symbol", SYMBOLS[s], "side", buy ? "BUY" : "SELL", "type", "LIMIT",
                        "price", price, "quantity", random.nextInt(1, 20)));
                String token = tokens.get(random.nextInt(tokens.size()));
                senders.submit(() -> {
                    try {
                        int status = http.send(request(orders + "/api/orders", token).POST(HttpRequest.BodyPublishers.ofString(body)).build(),
                                HttpResponse.BodyHandlers.discarding()).statusCode();
                        (status == 202 ? accepted : refused).incrementAndGet();
                    } catch (Exception e) {
                        refused.incrementAndGet();
                    }
                    answered.recordValue(System.nanoTime() - due); // from when it was DUE, not from when it was sent
                });
                if (i == count / 2) halfway = lag();
            }
            lag = lag();
            speed = speed(Math.max(10, seconds / 10 * 10));
        }
        double took = (System.nanoTime() - start) / 1e9;

        Map<String, double[]> stages = new LinkedHashMap<>();
        for (JsonNode stage : speed.get("stages")) {
            stages.put(stage.get("stage").asString(), new double[]{stage.get("p50").asLong() / 1e3, stage.get("p99").asLong() / 1e3});
        }
        boolean answers = !stages.isEmpty();
        double[] total = answers ? stages.remove("TOTAL") : new double[]{-1, -1};
        // One second's worth of orders in the pipe is normal. More than that, and still growing: it can't keep up.
        boolean keepsUp = answers && refused.get() == 0;
        for (String g : GROUPS) {
            keepsUp &= lag.get(g) < perSecond * 2L || lag.get(g) < halfway.get(g) * 1.2;
        }
        Map<String, Object> step = new LinkedHashMap<>();
        step.put("rate", perSecond);
        step.put("accepted", (int) Math.round(accepted.get() / took));
        step.put("refused", refused.get());
        step.put("acceptedP50", answered.getValueAtPercentile(50) / 1e6);
        step.put("acceptedP99", answered.getValueAtPercentile(99) / 1e6);
        step.put("totalP50", total[0]);
        step.put("totalP99", total[1]);
        step.put("stages", stages);
        step.put("slowest", stages.entrySet().stream().sorted((a, b) -> Double.compare(b.getValue()[0], a.getValue()[0])).limit(2)
                .map(e -> "%s %.1f ms".formatted(e.getKey(), e.getValue()[0])).collect(Collectors.joining(", ")));
        step.put("lag", lag);
        step.put("keepsUp", keepsUp);
        return step;
    }

    /** What the exchange measured itself. Empty if it is too busy to even tell us. */
    private JsonNode speed(int seconds) throws Exception {
        try {
            return get(orders + "/api/speed?seconds=" + seconds, tokens.getFirst());
        } catch (HttpTimeoutException overloaded) {
            return JSON.createObjectNode().set("stages", JSON.createArrayNode());
        }
    }

    /** Messages that were written but not yet read, per consumer group. */
    private Map<String, Long> lag() throws Exception {
        Map<String, Long> result = new LinkedHashMap<>();
        for (String group : GROUPS) {
            Map<TopicPartition, OffsetAndMetadata> read = kafka.listConsumerGroupOffsets(group).partitionsToOffsetAndMetadata().get();
            Map<TopicPartition, ListOffsetsResultInfo> end = kafka.listOffsets(read.keySet().stream()
                    .collect(Collectors.toMap(tp -> tp, tp -> OffsetSpec.latest()))).all().get();
            result.put(group, read.entrySet().stream().mapToLong(e -> Math.max(0, end.get(e.getKey()).offset() - e.getValue().offset())).sum());
        }
        return result;
    }

    /** Waits until everybody has caught up. @return how long that took */
    private long drain() throws Exception {
        long start = System.nanoTime();
        // Markers of finished transactions count as messages, so "nothing left" is a handful and not zero.
        while (lag().values().stream().anyMatch(l -> l > 12) && System.nanoTime() - start < 60e9) Thread.sleep(100);
        return (System.nanoTime() - start) / 1_000_000;
    }

    private static HttpRequest.Builder request(String url, String token) {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(10)).header("Content-Type", "application/json");
        return token == null ? b : b.header("Authorization", "Bearer " + token);
    }

    private JsonNode post(String url, Object body, String token) throws Exception {
        return read(request(url, token).POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body))).build());
    }

    private JsonNode get(String url, String token) throws Exception {
        return read(request(url, token).GET().build());
    }

    private JsonNode read(HttpRequest request) throws Exception {
        HttpResponse<String> r = http.send(request, HttpResponse.BodyHandlers.ofString());
        if (r.statusCode() >= 300) throw new IllegalStateException(request.uri() + " answered " + r.statusCode() + ": " + r.body());
        return JSON.readTree(r.body());
    }
}
