package com.stocks.agent.memory;

import com.stocks.agent.research.Finding;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.ai.vectorstore.filter.FilterExpressionBuilder;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * The exchange's memory of finished research: retrieval-augmented generation over its own experience. Every finished
 * run becomes one document (what was tested, what was chosen, what the skeptic said), Gemini turns it into a vector,
 * and Cassandra finds the runs most similar to a question.
 *
 * The hard part is not the search, it is what may be shown. A past run can know prices that lie in today's hidden
 * 30%, and showing it would quietly ruin the held-out test. So recall is point-in-time, like a backtest without
 * look-ahead: a past run's research facts are shown only if its research period ended before today's hidden period
 * starts, and its verdict only if its hidden period ended before then too.
 */
public class Memory {

    /** One past run, as far as it may be shown. verdictShown = false: its hidden period overlaps yours. */
    public record Recalled(String symbol, String period, long at, String facts, boolean verdictShown, Boolean heldUp,
                           Double unseenGain, Double unseenHeld) {
    }

    private final Supplier<VectorStore> store;

    /** @param store the vector store, or null when memory is off (no key, or no Cassandra); asked on every use */
    public Memory(Supplier<VectorStore> store) {
        this.store = store;
    }

    public boolean on() {
        try {
            return store.get() != null;
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** Keeps a finished run. @param name the market's name, for the search to match "Infosys" as well as INFY */
    public void remember(Finding f, String name, long atMillis) {
        VectorStore s = required();
        Map<String, Object> meta = new HashMap<>();
        meta.put("symbol", f.symbol());
        meta.put("period", f.period());
        meta.put("at", atMillis);
        meta.put("seen_to", f.seen().to());
        meta.put("unseen_to", f.unseen().to());
        meta.put("held_up", f.heldUp());
        meta.put("unseen_gain", f.unseen().gain());
        meta.put("unseen_held", f.unseen().held());
        meta.put("chosen", f.chosen().rule());
        s.add(List.of(new Document(UUID.randomUUID().toString(), text(f, name), meta)));
    }

    /**
     * The runs most like the question, among those whose research period ended by `hiddenFrom` (epoch seconds: where
     * the asking run's hidden period starts). The filter runs in Cassandra, on an indexed column.
     */
    public List<Recalled> recall(String question, long hiddenFrom, int k) {
        VectorStore s = required();
        var where = new FilterExpressionBuilder().lte("seen_to", hiddenFrom).build();
        List<Document> found = s.similaritySearch(SearchRequest.builder().query(question).topK(k).filterExpression(where).build());
        return found.stream().map(d -> {
            Map<String, Object> m = d.getMetadata();
            boolean verdict = number(m.get("unseen_to")) <= hiddenFrom;
            return new Recalled(String.valueOf(m.get("symbol")), String.valueOf(m.get("period")), number(m.get("at")), d.getText(), verdict,
                    verdict ? (Boolean) m.get("held_up") : null, verdict ? ((Number) m.get("unseen_gain")).doubleValue() : null,
                    verdict ? ((Number) m.get("unseen_held")).doubleValue() : null);
        }).toList();
    }

    /** What gets embedded and shown. Only research-period facts: the hidden results live in metadata, behind the rule. */
    static String text(Finding f, String name) {
        String tested = f.trials().stream().map(t -> String.format(Locale.ROOT, "- %s, tested by the %s: rule %+.2f%%, holding %+.2f%%, worst fall %.2f%%, %d round trips",
                t.rule(), t.by(), t.gain() * 100, t.held() * 100, t.worst() * 100, t.trips())).collect(Collectors.joining("\n"));
        String review = f.reviews().isEmpty() ? "No skeptic reviewed it." : f.reviews().stream()
                .map(r -> "Round " + r.round() + " (" + r.rule() + "): " + (!r.answered() ? "no verdict" : r.accepted() ? "the skeptic accepted"
                        : "the skeptic objected: " + String.join(" ", r.objections())))
                .collect(Collectors.joining("\n"));
        return "Research on " + f.symbol() + (name == null || name.isBlank() ? "" : " (" + name + ")") + ", " + words(f.period()) + ".\n"
                + "Rules tested in its research period:\n" + tested + "\n"
                + "Chosen: " + f.chosen().rule() + (f.why() == null || f.why().isBlank() ? "" : ". Reasons: " + f.why()) + "\n" + review;
    }

    static String words(String period) {
        return switch (period) {
            case "ONE_MONTH" -> "5-minute bars over a month";
            case "ONE_YEAR" -> "hourly bars over a year";
            default -> "daily bars over 5 years";
        };
    }

    private VectorStore required() {
        VectorStore s = store.get();
        if (s == null) throw new Off();
        return s;
    }

    private static long number(Object v) {
        return v instanceof Number n ? n.longValue() : Long.MAX_VALUE;
    }

    /** No embedding model (no key). */
    public static class Off extends RuntimeException {
        Off() {
            super("The research memory is off: it needs the Gemini key.");
        }
    }
}
