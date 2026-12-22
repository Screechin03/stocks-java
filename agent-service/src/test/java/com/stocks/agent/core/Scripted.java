package com.stocks.agent.core;

import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.metadata.ChatResponseMetadata;
import org.springframework.ai.chat.metadata.DefaultUsage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/**
 * A model that answers from a script instead of thinking: each call takes the next line. It also keeps every prompt
 * it was sent, so a test can check what the model was (and was not) told. 10 tokens per answer.
 */
public final class Scripted implements ChatModel {

    private final Deque<Object> lines = new ArrayDeque<>(); // an AssistantMessage to answer, or an exception to throw
    public final List<Prompt> prompts = new ArrayList<>();

    public Scripted says(String text) {
        lines.add(new AssistantMessage(text));
        return this;
    }

    /** @param arguments JSON, as a real model sends it */
    public Scripted calls(String text, String tool, String arguments) {
        lines.add(AssistantMessage.builder().content(text)
                .toolCalls(List.of(new AssistantMessage.ToolCall("call-" + (lines.size() + 1), "function", tool, arguments))).build());
        return this;
    }

    /** The next call fails, as a real provider's client does. */
    public Scripted fails(String message) {
        lines.add(new RuntimeException(message));
        return this;
    }

    public int left() {
        return lines.size();
    }

    @Override
    public ChatResponse call(Prompt prompt) {
        prompts.add(prompt);
        Object line = lines.isEmpty() ? new AssistantMessage("I have nothing more to say.") : lines.poll();
        if (line instanceof RuntimeException e) throw e;
        AssistantMessage next = (AssistantMessage) line;
        return new ChatResponse(List.of(new Generation(next)),
                ChatResponseMetadata.builder().usage(new DefaultUsage(7, 3)).build());
    }
}
