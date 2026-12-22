package com.stocks.replay;

import com.stocks.engine.BookState;

import java.util.List;
import java.util.Map;

/**
 * A SNAPSHOT: all the state of one PartitionEngine after the command at {@code nextOffset - 1}.
 * Restoring it and replaying from {@code nextOffset} must give exactly the engine you'd get by replaying from 0.
 * So every field of PartitionEngine that influences an event has to be in here.
 *
 * @param format      bumped when the meaning of this record changes; snapshots in another format are ignored
 * @param nextOffset  the first command NOT included
 * @param sequences   last event number per symbol. Without it, new events would reuse old IDs and every consumer
 *                    would throw them away as duplicates.
 */
public record EngineState(int format, long nextOffset, Map<String, Long> sequences, long newestOrderId,
                          List<Long> recentOrderIds, List<BookState> books) {

    public static final int FORMAT = 1;
}
