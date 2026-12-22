package com.stocks.agent.core;

import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.model.tool.ToolCallingChatOptions;
import org.springframework.ai.model.tool.ToolCallingManager;
import org.springframework.ai.model.tool.ToolExecutionResult;
import org.springframework.ai.tool.ToolCallback;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;

/**
 * The agent loop, written out instead of hidden in a framework: ask the model, run the tools it asks for, give it
 * the results, ask again. It stops when a tool says the work is done, when the budget of turns is spent, or when the
 * user cancels. LangGraph draws the same thing as a graph with two nodes ("agent", "tools") and one conditional edge.
 *
 * Owning the loop is what makes an agent safe to run: every step is seen (the listener), counted (the limits) and
 * stoppable (cancelled), and the loop can be tested with a scripted model instead of a real one.
 */
public final class AgentLoop {

    /** What the loop reports while it works, for the run's live log. */
    public interface Listener {
        void thought(String text);
        void calls(AssistantMessage.ToolCall call);
        void answered(ToolResponseMessage.ToolResponse response);

        default void note(String text) {
        }
    }

    /** @param tokens as counted by the model provider, prompt plus answer, over every turn */
    public record Outcome(boolean done, int turns, long tokens, String lastText) {
    }

    private final ChatModel model;
    private final ToolCallingManager tools;
    private final int maxTurns;
    private final Duration[] waits;

    /** @param tools runs the tools, and enforces per-tool limits (the model is told when a limit is reached) */
    public AgentLoop(ChatModel model, ToolCallingManager tools, int maxTurns) {
        this(model, tools, maxTurns, Duration.ofSeconds(20), Duration.ofSeconds(40));
    }

    /** @param waits how long to wait before each retry when the model's quota is full; tests pass zero */
    public AgentLoop(ChatModel model, ToolCallingManager tools, int maxTurns, Duration... waits) {
        this.model = model;
        this.tools = tools;
        this.maxTurns = maxTurns;
        this.waits = waits;
    }

    public Outcome run(String system, String task, List<ToolCallback> callbacks, BooleanSupplier done,
                       BooleanSupplier cancelled, Listener listener) {
        ToolCallingChatOptions options = optionsWith(callbacks);
        List<Message> messages = new ArrayList<>(List.of(new SystemMessage(system), new UserMessage(task)));
        long tokens = 0;
        String last = "";
        int nudges = 0;
        for (int turn = 1; turn <= maxTurns; turn++) {
            if (cancelled.getAsBoolean()) return new Outcome(false, turn - 1, tokens, last);
            Prompt prompt = new Prompt(messages, options);
            ChatResponse response = ask(prompt, cancelled, listener);
            if (response == null) return new Outcome(false, turn - 1, tokens, last); // cancelled while waiting
            tokens += tokens(response);
            AssistantMessage said = response.getResult().getOutput();
            if (said.getText() != null && !said.getText().isBlank()) {
                last = said.getText().strip();
                listener.thought(last);
            }
            if (!response.hasToolCalls()) {
                // A model that only talks has not done the work. Two reminders, then we give up on it.
                if (++nudges > 2) return new Outcome(false, turn, tokens, last);
                messages.add(said);
                messages.add(new UserMessage("Continue by calling one of your tools. Only a tool call counts."));
                continue;
            }
            said.getToolCalls().forEach(listener::calls);
            ToolExecutionResult result = tools.executeToolCalls(prompt, response);
            messages = new ArrayList<>(result.conversationHistory());
            if (messages.getLast() instanceof ToolResponseMessage answers) answers.getResponses().forEach(listener::answered);
            if (done.getAsBoolean()) return new Outcome(true, turn, tokens, last);
        }
        return new Outcome(false, maxTurns, tokens, last);
    }

    /**
     * One model call, retried when the quota is full for the minute (the free tier allows only a few requests a
     * minute, and two agents talking use them fast). Any other failure ends the run at once.
     */
    private ChatResponse ask(Prompt prompt, BooleanSupplier cancelled, Listener listener) {
        for (int attempt = 0; ; attempt++) {
            try {
                return model.call(prompt);
            } catch (RuntimeException e) {
                if (attempt >= waits.length || !Problems.quota(e)) throw e;
                listener.note("Gemini's quota is full for the minute. Waiting " + waits[attempt].toSeconds() + " seconds, then trying again.");
                long until = System.nanoTime() + waits[attempt].toNanos();
                while (System.nanoTime() < until) {
                    if (cancelled.getAsBoolean()) return null;
                    try {
                        Thread.sleep(Math.min(250, Math.max(1, (until - System.nanoTime()) / 1_000_000)));
                    } catch (InterruptedException stop) {
                        Thread.currentThread().interrupt();
                        return null;
                    }
                }
            }
        }
    }

    /** Every thought, call and answer goes to the run's live log, marked with the agent that said it. */
    public static Listener logTo(Run run, String who) {
        return new Listener() {
            @Override
            public void thought(String text) {
                run.log(who, "thought", text, null);
            }

            @Override
            public void calls(AssistantMessage.ToolCall call) {
                run.log(who, "tool", call.name(), call.arguments());
            }

            @Override
            public void answered(ToolResponseMessage.ToolResponse response) {
                run.log(who, "result", response.responseData(), response.name());
            }

            @Override
            public void note(String text) {
                run.log(who, "note", text, null);
            }
        };
    }

    /** One answer without tools, e.g. a debrief. */
    public static String say(ChatModel model, String system, String task, long[] tokens) {
        ChatResponse response = model.call(new Prompt(List.of(new SystemMessage(system), new UserMessage(task))));
        tokens[0] += tokens(response);
        String text = response.getResult().getOutput().getText();
        return text == null ? "" : text.strip();
    }

    /** The model's own settings (name, temperature) plus our tools. */
    private ToolCallingChatOptions optionsWith(List<ToolCallback> callbacks) {
        ChatOptions base = model.getDefaultOptions();
        if (base instanceof ToolCallingChatOptions own) return own.mutate().toolCallbacks(callbacks).build();
        return ToolCallingChatOptions.builder().toolCallbacks(callbacks).build();
    }

    private static long tokens(ChatResponse response) {
        if (response.getMetadata() == null || response.getMetadata().getUsage() == null) return 0;
        Integer total = response.getMetadata().getUsage().getTotalTokens();
        return total == null ? 0 : total;
    }
}
