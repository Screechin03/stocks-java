package com.stocks.agent.core;

import org.springframework.stereotype.Component;

import java.time.Clock;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Runs kept in memory: they are short (minutes) and their value is watching them happen. A restart forgets them,
 * which is said on the screen. Bounded, so a busy day can't fill the heap.
 */
@Component
public class Runs {

    private static final int KEEP = 300;

    private final Clock clock;
    private final Map<String, Run> runs = new LinkedHashMap<>();

    public Runs(Clock clock) {
        this.clock = clock;
    }

    /** One unfinished run of each kind per user: agents cost money, and two at once only confuse. */
    public synchronized Run start(String owner, Run.Kind kind) {
        boolean busy = runs.values().stream().anyMatch(r -> r.owner().equals(owner) && r.kind() == kind && !r.over());
        if (busy) throw new Busy("You already have an agent of this kind at work. Wait for it, or cancel it.");
        if (runs.size() >= KEEP) {
            runs.values().stream().filter(Run::over).min(Comparator.comparing(Run::created))
                    .ifPresent(oldest -> runs.remove(oldest.id()));
        }
        Run run = new Run(UUID.randomUUID().toString(), owner, kind, clock.instant());
        runs.put(run.id(), run);
        return run;
    }

    /** Only the owner sees a run: someone else's id is as good as a missing one. */
    public synchronized Optional<Run> find(String id, String owner) {
        return Optional.ofNullable(runs.get(id)).filter(r -> r.owner().equals(owner));
    }

    public synchronized List<Run> of(String owner) {
        return runs.values().stream().filter(r -> r.owner().equals(owner))
                .sorted(Comparator.comparing(Run::created).reversed()).limit(20).toList();
    }

    public static class Busy extends RuntimeException {
        public Busy(String message) {
            super(message);
        }
    }
}
