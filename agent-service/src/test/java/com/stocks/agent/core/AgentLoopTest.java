package com.stocks.agent.core;

import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.model.tool.DefaultToolCallingManager;
import org.springframework.ai.model.tool.ToolCallLimitBehavior;
import org.springframework.ai.support.ToolCallbacks;
import org.springframework.ai.tool.annotation.Tool;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class AgentLoopTest {

    /** Two tools: one that works, one that finishes. */
    static class Counter {
        int added;
        boolean finished;

        @Tool(description = "add a number")
        String add(int n) {
            added += n;
            return "total " + added;
        }

        @Tool(description = "finish")
        String finish() {
            finished = true;
            return "done";
        }
    }

    static class Log implements AgentLoop.Listener {
        final List<String> lines = new ArrayList<>();

        public void thought(String text) { lines.add("thought: " + text); }
        public void calls(AssistantMessage.ToolCall call) { lines.add("tool: " + call.name() + " " + call.arguments()); }
        public void answered(ToolResponseMessage.ToolResponse r) { lines.add("result: " + r.responseData()); }
    }

    private static AgentLoop loop(Scripted model, int turns) {
        return new AgentLoop(model, DefaultToolCallingManager.builder().build(), turns);
    }

    @Test
    void runsTheToolsTheModelAsksForUntilItIsDone() {
        Counter counter = new Counter();
        Scripted model = new Scripted()
                .calls("First add two.", "add", "{\"n\":2}")
                .calls("Now three.", "add", "{\"n\":3}")
                .calls("", "finish", "{}");
        Log log = new Log();

        AgentLoop.Outcome outcome = loop(model, 10).run("system", "task", List.of(ToolCallbacks.from(counter)),
                () -> counter.finished, () -> false, log);

        assertThat(outcome.done()).isTrue();
        assertThat(outcome.turns()).isEqualTo(3);
        assertThat(outcome.tokens()).isEqualTo(30);
        assertThat(counter.added).isEqualTo(5);
        assertThat(log.lines).containsExactly(
                "thought: First add two.", "tool: add {\"n\":2}", "result: \"total 2\"",
                "thought: Now three.", "tool: add {\"n\":3}", "result: \"total 5\"",
                "tool: finish {}", "result: \"done\"");
        // the model saw the first result before its second turn
        assertThat(model.prompts.get(1).getInstructions().getLast()).isInstanceOf(ToolResponseMessage.class);
    }

    @Test
    void aModelThatOnlyTalksIsRemindedTwiceThenStopped() {
        Counter counter = new Counter();
        Scripted model = new Scripted().says("I think").says("I still think").says("Thinking more");

        AgentLoop.Outcome outcome = loop(model, 10).run("s", "t", List.of(ToolCallbacks.from(counter)), () -> counter.finished, () -> false, new Log());

        assertThat(outcome.done()).isFalse();
        assertThat(outcome.turns()).isEqualTo(3);
        assertThat(model.prompts.get(1).getInstructions().getLast().getText()).contains("calling one of your tools");
    }

    @Test
    void theBudgetOfTurnsIsARealLimit() {
        Counter counter = new Counter();
        Scripted model = new Scripted();
        for (int i = 0; i < 20; i++) model.calls("", "add", "{\"n\":1}");

        AgentLoop.Outcome outcome = loop(model, 4).run("s", "t", List.of(ToolCallbacks.from(counter)), () -> counter.finished, () -> false, new Log());

        assertThat(outcome.done()).isFalse();
        assertThat(counter.added).isEqualTo(4);
    }

    @Test
    void theFrameworkLimitTellsTheModelInsteadOfRunningTheTool() {
        Counter counter = new Counter();
        Scripted model = new Scripted();
        for (int i = 0; i < 5; i++) model.calls("", "add", "{\"n\":1}");
        var limited = DefaultToolCallingManager.builder().maxCallsPerTool("add", 2).onLimitExceeded(ToolCallLimitBehavior.RETURN_ERROR_RESPONSE).build();
        Log log = new Log();

        new AgentLoop(model, limited, 5).run("s", "t", List.of(ToolCallbacks.from(counter)), () -> counter.finished, () -> false, log);

        assertThat(counter.added).isEqualTo(2);
        assertThat(log.lines.getLast()).startsWith("result: ").doesNotContain("total");
    }

    @Test
    void cancellingStopsBeforeTheNextTurn() {
        Counter counter = new Counter();
        Scripted model = new Scripted().calls("", "add", "{\"n\":1}").calls("", "add", "{\"n\":1}");
        boolean[] cancel = {false};
        AgentLoop.Listener stopAfterFirst = new Log() {
            @Override
            public void answered(ToolResponseMessage.ToolResponse r) {
                cancel[0] = true;
            }
        };

        AgentLoop.Outcome outcome = loop(model, 10).run("s", "t", List.of(ToolCallbacks.from(counter)), () -> false, () -> cancel[0], stopAfterFirst);

        assertThat(outcome.turns()).isEqualTo(1);
        assertThat(counter.added).isEqualTo(1);
        assertThat(model.prompts).hasSize(1);
    }

    @Test
    void aFullQuotaIsWaitedOutButOtherFailuresAreNot() {
        Counter counter = new Counter();
        Scripted model = new Scripted().fails("429 RESOURCE_EXHAUSTED: quota exceeded").calls("", "finish", "{}");
        List<String> notes = new ArrayList<>();
        Log log = new Log() {
            @Override
            public void note(String text) { notes.add(text); }
        };

        AgentLoop.Outcome outcome = new AgentLoop(model, DefaultToolCallingManager.builder().build(), 3, java.time.Duration.ZERO)
                .run("s", "t", List.of(ToolCallbacks.from(counter)), () -> counter.finished, () -> false, log);

        assertThat(outcome.done()).isTrue();
        assertThat(notes).singleElement().asString().contains("quota is full");

        Scripted broken = new Scripted().fails("400 INVALID_ARGUMENT");
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> new AgentLoop(broken, DefaultToolCallingManager.builder().build(), 3, java.time.Duration.ZERO)
                .run("s", "t", List.of(ToolCallbacks.from(new Counter())), () -> false, () -> false, new Log())).hasMessageContaining("400");
    }
}
