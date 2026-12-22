package com.stocks.agent.eval;

import com.stocks.agent.core.Brain;
import com.stocks.agent.core.Problems;
import com.stocks.agent.core.Run;
import com.stocks.agent.core.Run.Stage;
import com.stocks.agent.core.Runs;
import com.stocks.agent.eval.Report.Item;
import com.stocks.agent.eval.Report.Setup;
import com.stocks.agent.research.Finding;
import com.stocks.agent.research.Researcher;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClientResponseException;

import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Measures whether the second agent and the memory are worth their cost. The same research tasks run under each
 * set-up, back to back, and every result is judged by code on the hidden 30%. One evaluation proves little; the
 * report says how sure it is (a sign test) instead of declaring a winner.
 *
 * Evaluations never write to the research memory: the set-ups would otherwise learn from each other mid-test.
 */
@Component
public class Evaluation {

    private static final Logger log = LoggerFactory.getLogger(Evaluation.class);
    static final int MAX_RESEARCHES = 24;

    public record Request(List<String> symbols, List<String> periods, List<Setup> setups, int tries) {
    }

    private final Brain brain;
    private final Researcher researcher;
    private final Runs runs;
    private final ExecutorService threads;
    private final Clock clock;
    /** Gemini's quota is shared: one evaluation at a time on the whole exchange. */
    private final AtomicReference<String> live = new AtomicReference<>();

    public Evaluation(Brain brain, Researcher researcher, Runs runs, ExecutorService threads, Clock clock) {
        this.brain = brain;
        this.researcher = researcher;
        this.runs = runs;
        this.threads = threads;
        this.clock = clock;
    }

    public Run start(String owner, String token, Request r) {
        List<String> symbols = distinct(r.symbols());
        List<String> periods = distinct(r.periods());
        List<Setup> setups = r.setups() == null ? List.of() : List.copyOf(new LinkedHashSet<>(r.setups()));
        if (symbols.isEmpty() || periods.isEmpty() || setups.isEmpty()) throw new IllegalArgumentException("choose at least one market, one history and one set-up");
        List<Researcher.Task> tasks = new ArrayList<>();
        for (String s : symbols) for (String p : periods) tasks.add(researcher.check(new Researcher.Request(s, p, null, r.tries())));
        int planned = tasks.size() * setups.size();
        if (planned > MAX_RESEARCHES) throw new IllegalArgumentException("at most " + MAX_RESEARCHES + " researches in one evaluation, not " + planned);
        ChatModel model = brain.get();
        if (!live.compareAndSet(null, "starting")) throw new Runs.Busy("An evaluation is already running on the exchange. Try again when it ends.");
        Run run;
        try {
            run = runs.start(owner, Run.Kind.EVAL);
        } catch (RuntimeException e) {
            live.set(null);
            throw e;
        }
        live.set(run.id());
        run.result(Report.of(planned, List.of()));
        run.log("note", String.format(Locale.ROOT, "Evaluating %d tasks under %d set-ups: %d researches. Each is judged on its hidden 30%%.",
                tasks.size(), setups.size(), planned), null);
        threads.submit(() -> work(run, model, token, tasks, setups, planned));
        return run;
    }

    private void work(Run run, ChatModel model, String token, List<Researcher.Task> tasks, List<Setup> setups, int planned) {
        List<Item> items = new ArrayList<>();
        try {
            for (int t = 0; t < tasks.size() && !run.cancelled(); t++) {
                Researcher.Task task = tasks.get(t);
                // Rotate which set-up goes first, so none always gets the freshest prices or the busiest quota.
                for (int k = 0; k < setups.size() && !run.cancelled(); k++) {
                    Setup setup = setups.get((t + k) % setups.size());
                    Item item = one(run, model, token, t + 1, task, setup);
                    items.add(item);
                    run.result(Report.of(planned, items));
                    run.log("note", line(item), item);
                    if (item.error() != null && item.error().startsWith("Your login expired")) {
                        run.fail(item.error());
                        return;
                    }
                }
            }
            if (run.cancelled()) {
                run.move(Set.of(Stage.THINKING), Stage.CANCELLED);
                return;
            }
            run.move(Set.of(Stage.THINKING), Stage.DONE);
        } catch (RuntimeException e) {
            log.warn("evaluation {} failed", run.id(), e);
            run.fail(Problems.say(e));
        } finally {
            live.compareAndSet(run.id(), null);
        }
    }

    private Item one(Run eval, ChatModel model, String token, int n, Researcher.Task task, Setup setup) {
        // A run of its own for the agents' chatter; the evaluation keeps only the outcome. Cancelling the
        // evaluation cancels it.
        Run inner = new Run(eval.id() + "-" + n + "-" + setup, eval.owner(), Run.Kind.RESEARCH, clock.instant()).under(eval);
        Researcher.Options options = new Researcher.Options(setup != Setup.SOLO, setup == Setup.SKEPTIC_MEMORY);
        String symbol = task.market().symbol();
        try {
            Finding f = researcher.research(inner, model, token, task, options);
            eval.addTokens(inner.tokens());
            if (f == null) return failed(n, symbol, task.period(), setup, "cancelled", null, inner.tokens());
            boolean changed = !f.reviews().isEmpty() && !f.reviews().getFirst().rule().equals(f.chosen().rule());
            return new Item(n, symbol, task.period(), setup, "done", f.chosen().rule(), f.heldUp(), f.seen().gain() - f.seen().held(),
                    f.unseen().gain() - f.unseen().held(), f.unseen().worst(), f.unseen().trips(), f.reviews().size(), changed, inner.tokens(), null);
        } catch (RuntimeException e) {
            eval.addTokens(inner.tokens());
            String why = e instanceof RestClientResponseException r && r.getStatusCode().value() == 401 ? Problems.say(e)
                    : e.getMessage() != null && e.getClass().getSimpleName().equals("NoRuleTested") ? e.getMessage() : Problems.say(e);
            return failed(n, symbol, task.period(), setup, "failed", why, inner.tokens());
        }
    }

    private static Item failed(int n, String symbol, String period, Setup setup, String status, String error, long tokens) {
        return new Item(n, symbol, period, setup, status, null, null, null, null, null, null, 0, false, tokens, error);
    }

    private static String line(Item i) {
        String who = switch (i.setup()) {
            case SOLO -> "researcher alone";
            case SKEPTIC -> "with the skeptic";
            case SKEPTIC_MEMORY -> "with the skeptic and memory";
        };
        if (!i.done()) return "Task " + i.task() + ", " + i.symbol() + ", " + who + ": " + (i.error() == null ? i.status() : i.error());
        return String.format(Locale.ROOT, "Task %d, %s, %s: chose %s, %s on hidden data (%+.1f%% against holding).", i.task(), i.symbol(), who,
                i.chosen(), i.heldUp() ? "held up" : "did not hold up", i.unseenExcess() * 100);
    }

    private static List<String> distinct(List<String> in) {
        return in == null ? List.of() : in.stream().filter(s -> s != null && !s.isBlank()).distinct().toList();
    }
}
