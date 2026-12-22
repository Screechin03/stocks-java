package com.stocks.agent.core;

import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.model.tool.DefaultToolCallingManager;
import org.springframework.ai.model.tool.ToolCallLimitBehavior;
import org.springframework.ai.support.ToolCallbacks;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;

import java.time.Duration;
import java.util.List;

/**
 * A second agent whose only job is to review the first one's work: the generator and critic pattern (Anthropic calls
 * it evaluator-optimizer). The critic has its own instructions, its own tools to check things for itself, and one
 * way to finish: `verdict`. Its objections go back to the first agent, which must answer them.
 *
 * Two agents are better than one only when the critic sees something the author cannot: here it gets tools the
 * author never used (the two halves of the research period, recent price moves) and a role that rewards doubt.
 */
public final class Critic {

    /** @param answered false when the critic never gave a verdict; then it counts as no objection */
    public record Verdict(boolean accepted, List<String> objections, boolean answered) {
    }

    /** The critic's one way to finish. */
    static final class Bench {
        private volatile Verdict verdict;

        @Tool(name = "verdict", description = """
                Give your verdict, exactly once, at the end. accept = true if the work may go ahead as it is.
                Otherwise list concrete objections, each one saying what is wrong and what to do about it.""")
        String verdict(@ToolParam(description = "true to accept, false to send it back") boolean accept,
                       @ToolParam(description = "the objections, one sentence each; empty when you accept", required = false) List<String> objections) {
            List<String> clean = objections == null ? List.of() : objections.stream().filter(o -> o != null && !o.isBlank()).map(String::strip).toList();
            if (!accept && clean.isEmpty()) return "An objection needs a reason. List what is wrong, or accept.";
            verdict = new Verdict(accept, accept ? List.of() : clean, true);
            return "Noted. Stop here.";
        }
    }

    private final ChatModel model;
    private final int maxTurns;
    private final Duration[] waits;

    public Critic(ChatModel model, int maxTurns, Duration... waits) {
        this.model = model;
        this.maxTurns = maxTurns;
        this.waits = waits;
    }

    /**
     * Runs one review to its verdict.
     *
     * @param checks the objects whose @Tool methods the critic may use to check the work
     */
    public Verdict review(String who, String system, String task, int maxChecks, Run run, Object... checks) {
        Bench bench = new Bench();
        var manager = DefaultToolCallingManager.builder().maxTotalToolCalls(maxChecks + 3)
                .onLimitExceeded(ToolCallLimitBehavior.RETURN_ERROR_RESPONSE).build();
        AgentLoop loop = waits.length == 0 ? new AgentLoop(model, manager, maxTurns) : new AgentLoop(model, manager, maxTurns, waits);
        Object[] tools = java.util.Arrays.copyOf(checks, checks.length + 1);
        tools[checks.length] = bench;
        AgentLoop.Outcome outcome = loop.run(system, task, List.of(ToolCallbacks.from(tools)),
                () -> bench.verdict != null, run::cancelled, AgentLoop.logTo(run, who));
        run.addTokens(outcome.tokens());
        return bench.verdict != null ? bench.verdict : new Verdict(true, List.of(), false);
    }
}
