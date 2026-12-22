package com.stocks.agent.core;

import org.springframework.ai.chat.model.ChatModel;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.function.Supplier;

/**
 * The model, if there is one. Without GEMINI_API_KEY the service still starts (the rest of the exchange must not
 * depend on an outside AI) and says what is missing instead of failing in the middle of a run.
 */
@Component
public class Brain implements Supplier<ChatModel> {

    private final ObjectProvider<ChatModel> models;
    private final boolean keyed;
    private final String name;

    public Brain(ObjectProvider<ChatModel> models, @Value("${spring.ai.google.genai.api-key:}") String key,
                 @Value("${spring.ai.google.genai.chat.model:}") String name) {
        this.models = models;
        this.keyed = !key.isBlank();
        this.name = name;
    }

    public boolean ready() {
        return keyed && models.getIfAvailable() != null;
    }

    public String name() {
        return name;
    }

    @Override
    public ChatModel get() {
        if (!ready()) throw new NoModel();
        return models.getObject();
    }

    public static class NoModel extends RuntimeException {
        NoModel() {
            super("The agents need a Gemini API key. Set GEMINI_API_KEY in the shell that runs dev.sh, then ./dev.sh restart agent-service");
        }
    }
}
