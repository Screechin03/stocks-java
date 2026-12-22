package com.stocks.agent.core;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;

/**
 * One piece of work by an agent, from the question to the answer. Its stage only moves along the arrows below, so
 * two clicks (approve and cancel at once, say) can never both win:
 *
 * <pre>
 *   THINKING -> AWAITING_APPROVAL -> RUNNING -> DEBRIEFING -> DONE
 *      |              |                 |            |
 *      +--> DONE      +--> REJECTED     +------------+--> CANCELLED      and any of them --> FAILED
 * </pre>
 */
public final class Run {

    public enum Kind { RESEARCH, DIRECTOR, EVAL, COACH }

    public enum Stage {
        THINKING, AWAITING_APPROVAL, RUNNING, DEBRIEFING, DONE, FAILED, CANCELLED, REJECTED;

        boolean over() {
            return this == DONE || this == FAILED || this == CANCELLED || this == REJECTED;
        }
    }

    /**
     * One line of the live log. type: thought, tool, result, trial, step, note. data: anything the screen can draw.
     * who: which agent (researcher, skeptic, planner, risk), or null for the code around them.
     */
    public record Event(int n, Instant at, String who, String type, String text, Object data) {
    }

    private final String id;
    private final String owner;
    private final Kind kind;
    private final Instant created;
    private final List<Event> events = new CopyOnWriteArrayList<>();
    private final AtomicLong tokens = new AtomicLong();
    private volatile Stage stage = Stage.THINKING;
    private volatile Object result;
    private volatile String error;
    private volatile boolean cancelled;
    private volatile Run parent;

    public Run(String id, String owner, Kind kind, Instant created) {
        this.id = id;
        this.owner = owner;
        this.kind = kind;
        this.created = created;
    }

    /** Moves to `to` only if the run is now in one of `from`. @return whether it moved */
    public synchronized boolean move(Set<Stage> from, Stage to) {
        if (!from.contains(stage)) return false;
        stage = to;
        return true;
    }

    public synchronized void fail(String why) {
        if (stage.over()) return;
        error = why;
        stage = Stage.FAILED;
    }

    public void log(String type, String text, Object data) {
        log(null, type, text, data);
    }

    public void log(String who, String type, String text, Object data) {
        synchronized (events) {
            events.add(new Event(events.size(), Instant.now(), who, type, text, data));
        }
    }

    public List<Event> since(int n) {
        return events.subList(Math.min(Math.max(n, 0), events.size()), events.size());
    }

    public void cancel() {
        cancelled = true;
    }

    public boolean cancelled() {
        return cancelled || (parent != null && parent.cancelled());
    }

    /** A run that is part of a bigger one (a research inside an evaluation): cancelling the parent cancels it. */
    public Run under(Run parent) {
        this.parent = parent;
        return this;
    }

    public void addTokens(long n) {
        tokens.addAndGet(n);
    }

    public void result(Object result) {
        this.result = result;
    }

    public String id() { return id; }
    public String owner() { return owner; }
    public Kind kind() { return kind; }
    public Instant created() { return created; }
    public Stage stage() { return stage; }
    public boolean over() { return stage.over(); }
    public long tokens() { return tokens.get(); }
    public Object result() { return result; }
    public String error() { return error; }
}
