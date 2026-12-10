package com.stocks.order.matching;

import com.stocks.engine.CancelResult;
import com.stocks.engine.MatchResult;

/** Receives the engine's output. In Phase 3 these become Kafka messages consumed from the trades topic. */
public interface EngineEventListener {

    void onMatchResult(MatchResult result);

    void onCancelResult(CancelResult result);
}
