package com.stocks.agent.core;

import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Runs before any bean exists. Without an API key, Spring AI's Gemini setup refuses to start, and with it this whole
 * service. So when the key is missing we switch Gemini off: the service starts, and Brain tells the user what to set.
 * Registered in META-INF/spring.factories, not as a bean: beans come too late.
 *
 * Three switches, because Spring AI wires three things: the chat model (spring.ai.model.chat=none), the embedding
 * model (spring.ai.model.embedding.text=none), and the embedding connection, which has no switch of its own and,
 * with no key, decides it must be Google Cloud and asks for a project id. That one is left out of auto-configuration.
 * The exclude list is a list: a property source can't add to it, only replace it, so we copy what is there and add.
 */
public class NoKeyNoModel implements EnvironmentPostProcessor {

    static final String EMBEDDING_CONNECTION = "org.springframework.ai.model.google.genai.autoconfigure.embedding.GoogleGenAiEmbeddingConnectionAutoConfiguration";

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        String key = environment.getProperty("spring.ai.google.genai.api-key", "");
        if (!key.isBlank() || environment.containsProperty("spring.ai.model.chat")) return;
        List<String> excluded = new ArrayList<>(Binder.get(environment).bind("spring.autoconfigure.exclude", Bindable.listOf(String.class)).orElse(List.of()));
        excluded.add(EMBEDDING_CONNECTION);
        environment.getPropertySources().addFirst(new MapPropertySource("no-gemini-key", Map.of(
                "spring.ai.model.chat", "none",
                "spring.ai.model.embedding.text", "none",
                "spring.autoconfigure.exclude", String.join(",", excluded))));
    }
}
