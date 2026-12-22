package com.stocks.agent.core;

import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

/** A failure in words a learner can act on, instead of a stack trace. */
public final class Problems {

    private Problems() {
    }

    /** Gemini's free tier allows a few requests a minute: a busy minute is worth waiting out, not failing on. */
    public static boolean quota(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            String text = String.valueOf(t.getMessage()).toLowerCase();
            if (text.contains("429") || text.contains("quota") || text.contains("resource_exhausted") || text.contains("rate limit")) return true;
        }
        return false;
    }

    public static String say(Throwable e) {
        String text = String.valueOf(e.getMessage()).toLowerCase();
        if (e instanceof RestClientResponseException r && r.getStatusCode().value() == 401)
            return "Your login expired while the agents worked (a login lasts 2 hours). Log in again and start a new run.";
        if (e instanceof RestClientException) return "Part of the exchange did not answer. Check that every service is up, then try again.";
        if (text.contains("api key") || text.contains("api_key") || text.contains("permission") || text.contains("401") || text.contains("403"))
            return "Gemini refused the API key. Check GEMINI_API_KEY, then restart agent-service.";
        if (text.contains("429") || text.contains("quota") || text.contains("resource_exhausted"))
            return "Gemini's free quota is used up for now. Wait a minute and try again.";
        if (text.contains("404") || text.contains("not found")) return "Gemini does not know the model name. Set GEMINI_MODEL to a model your key can use.";
        return "The agent stopped: " + e.getClass().getSimpleName() + ". Details are in the agent-service log.";
    }
}
