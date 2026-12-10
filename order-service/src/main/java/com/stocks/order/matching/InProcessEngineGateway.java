package com.stocks.order.matching;

import com.stocks.engine.MatchingEngine;
import com.stocks.engine.Order;
import com.stocks.engine.OrderBook;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * Runs the Phase 1 engine inside this JVM, on ONE dedicated thread.
 *
 * The problem it solves: Tomcat serves HTTP requests on ~200 threads at once, but MatchingEngine is
 * deliberately not thread-safe. So request threads never touch the engine; they put a task on a
 * single-thread executor's queue, and the "engine" thread runs tasks one by one, in arrival order.
 * (This is the single-writer principle. In Phase 3, a Kafka partition plays the role of this queue.)
 *
 * Also demonstrates the bean lifecycle; watch the log lines on startup and shutdown.
 */
@Component
public class InProcessEngineGateway implements EngineGateway {

    private static final Logger log = LoggerFactory.getLogger(InProcessEngineGateway.class);

    private final MatchingEngine engine = new MatchingEngine();
    private final EngineEventListener listener;
    private ExecutorService engineThread;

    // Lifecycle step 1+2: Spring calls the constructor, passing the dependencies (constructor injection).
    public InProcessEngineGateway(EngineEventListener listener) {
        this.listener = listener;
        log.info("[lifecycle] constructor: dependencies injected ({})", listener.getClass().getSimpleName());
    }

    // Lifecycle step 3: called once, after ALL dependencies are injected. Safe place to start resources.
    @PostConstruct
    void start() {
        engineThread = Executors.newSingleThreadExecutor(r -> new Thread(r, "engine"));
        log.info("[lifecycle] @PostConstruct: engine thread started");
    }

    // Lifecycle last step: called when the ApplicationContext closes (Ctrl+C, SIGTERM). Finish queued orders, then stop.
    @PreDestroy
    void stop() throws InterruptedException {
        log.info("[lifecycle] @PreDestroy: draining engine queue...");
        engineThread.shutdown(); // stop accepting new tasks, run the ones already queued
        if (!engineThread.awaitTermination(5, TimeUnit.SECONDS)) {
            log.warn("[lifecycle] engine did not drain in 5s, forcing shutdown");
            engineThread.shutdownNow();
        }
        log.info("[lifecycle] @PreDestroy: engine thread stopped");
    }

    @Override
    public void submit(Order order) {
        engineThread.execute(() -> runSafely(() -> listener.onMatchResult(engine.submit(order))));
    }

    @Override
    public void cancel(String symbol, long orderId) {
        engineThread.execute(() -> runSafely(() -> listener.onCancelResult(engine.cancel(symbol, orderId))));
    }

    /** Even READS go through the engine thread: reading a TreeMap while another thread modifies it is unsafe. */
    @Override
    public CompletableFuture<BookDepth> depth(String symbol, int levels) {
        return CompletableFuture.supplyAsync(() -> engine.book(symbol)
                .map(b -> snapshot(b, levels))
                .orElse(new BookDepth(symbol, List.of(), List.of())), engineThread);
    }

    private static BookDepth snapshot(OrderBook book, int levels) {
        return new BookDepth(book.symbol(), book.bidLevels(levels), book.askLevels(levels));
    }

    /** A task that throws inside an executor fails silently unless we catch and log it ourselves. */
    private static void runSafely(Runnable task) {
        try {
            task.run();
        } catch (RuntimeException e) {
            log.error("engine task failed", e);
        }
    }
}
