package com.stocks.agent.memory;

import org.springframework.ai.document.Document;
import org.springframework.ai.embedding.Embedding;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.embedding.EmbeddingRequest;
import org.springframework.ai.embedding.EmbeddingResponse;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * An embedding model for tests: each word adds to one of 64 slots, so texts sharing words point the same way. Crude,
 * but deterministic, free and enough to check that similar runs are found first.
 */
public final class Words implements EmbeddingModel {

    static final int SLOTS = 64;
    public int calls;

    public static float[] vector(String text) {
        float[] v = new float[SLOTS];
        for (String w : text.toLowerCase(Locale.ROOT).split("[^a-z0-9]+")) {
            if (w.length() < 3) continue;
            v[Math.floorMod(w.hashCode(), SLOTS)] += 1;
        }
        double norm = 0;
        for (float x : v) norm += x * x;
        if (norm == 0) v[0] = 1;
        else for (int i = 0; i < SLOTS; i++) v[i] /= (float) Math.sqrt(norm);
        return v;
    }

    @Override
    public EmbeddingResponse call(EmbeddingRequest request) {
        calls++;
        List<Embedding> out = new ArrayList<>();
        for (int i = 0; i < request.getInstructions().size(); i++) out.add(new Embedding(vector(request.getInstructions().get(i)), i));
        return new EmbeddingResponse(out);
    }

    @Override
    public float[] embed(Document document) {
        calls++;
        return vector(document.getText());
    }

    @Override
    public int dimensions() {
        return SLOTS;
    }
}
