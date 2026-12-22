package com.stocks.agent.research;

import com.stocks.agent.core.Run;
import com.stocks.agent.memory.Memory;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;

/**
 * The memory as a tool: the agent decides whether and what to look up, which makes this agentic RAG rather than a
 * fixed "retrieve, then answer". Each lookup costs a call to the embedding model, so each agent gets a few.
 */
final class Recall {

    private final Memory memory;
    private final Desk desk;
    private final Run run;
    private final String who;
    private final int lookups;
    private int used;

    Recall(Memory memory, Desk desk, Run run, String who, int lookups) {
        this.memory = memory;
        this.desk = desk;
        this.run = run;
        this.who = who;
        this.lookups = lookups;
    }

    @Tool(name = "pastResearch", description = """
            Search the exchange's memory of earlier research runs, by meaning. You get up to 4 similar runs: the rules
            they tested and how those did in their own research period, what was chosen and what a skeptic said. A
            run's final verdict on its hidden data is included only when that data lies entirely before your own
            hidden period; otherwise it would leak your test, so it is withheld.""")
    synchronized String pastResearch(@ToolParam(description = "what you want to know, e.g. 'trend rules on IT shares with hourly bars'") String question) {
        if (used >= lookups) return "No lookups left. Use what you found.";
        used++;
        long hiddenFrom = desk.hiddenFrom();
        List<Memory.Recalled> found = memory.recall(question, hiddenFrom, 4);
        run.log(who, "memory", question, found.size());
        if (found.isEmpty()) return "Nothing in memory yet that is old enough to show without leaking your hidden period.";
        return found.stream().map(r -> r.facts() + "\n" + (r.verdictShown()
                ? String.format(Locale.ROOT, "Its verdict on its own hidden 30%%: %s (rule %+.2f%%, holding %+.2f%%).",
                        r.heldUp() ? "held up" : "did not hold up", r.unseenGain() * 100, r.unseenHeld() * 100)
                : "Its verdict is withheld: its hidden period overlaps yours.")
                + " Researched " + ago(r.at()) + ".").collect(Collectors.joining("\n\n"));
    }

    private static String ago(long atMillis) {
        Duration d = Duration.between(Instant.ofEpochMilli(atMillis), Instant.now());
        if (d.toHours() < 1) return "less than an hour ago";
        if (d.toDays() < 1) return d.toHours() + " hours ago";
        return d.toDays() + " days ago";
    }
}
