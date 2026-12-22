package com.stocks.history.past;

import com.datastax.oss.driver.api.core.CqlSession;
import com.datastax.oss.driver.api.core.cql.PreparedStatement;
import com.datastax.oss.driver.api.core.cql.Row;
import com.datastax.oss.driver.api.core.cql.SimpleStatement;
import com.stocks.history.FillStore;
import com.stocks.replay.EngineState;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.time.Instant;
import java.util.Optional;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

import static com.datastax.oss.driver.api.core.data.ByteUtils.getArray;

/** Engines as they were, one per {@link Recorder#EVERY} commands. Writing the same one again changes nothing. */
@Repository
class Checkpoints {

    private static final long PART = 1_000_000;
    private static final JsonMapper JSON = JsonMapper.builder().build();

    record Market(int log, Instant since) {
    }

    private final CqlSession cql;
    private final PreparedStatement insert;
    private final PreparedStatement newestBefore;
    private final PreparedStatement insertMarket;
    private final PreparedStatement selectMarket;

    /** @param tablesExist FillStore runs schema.cql, so it has to be built first */
    Checkpoints(CqlSession cql, FillStore tablesExist) {
        this.cql = cql;
        insert = prepare("INSERT INTO history.checkpoints (log, format, part, next_offset, state) VALUES (?, ?, ?, ?, ?)");
        newestBefore = prepare("""
                SELECT state FROM history.checkpoints
                WHERE log = ? AND format = ? AND part = ? AND next_offset <= ? LIMIT 1""");
        insertMarket = prepare("INSERT INTO history.markets (symbol, log, since) VALUES (?, ?, ?)");
        selectMarket = prepare("SELECT log, since FROM history.markets WHERE symbol = ?");
    }

    void save(int log, EngineState state) {
        cql.execute(insert.bind(log, state.format(), state.nextOffset() / PART, state.nextOffset(), zip(state)));
    }

    /** The newest one that contains nothing from {@code offset} or later. None? Then start with an empty engine. */
    Optional<EngineState> before(int log, long offset) {
        for (long part = offset / PART; part >= 0; part--) {
            Row row = cql.execute(newestBefore.bind(log, EngineState.FORMAT, part, offset)).one();
            if (row != null) {
                return Optional.of(unzip(row.getByteBuffer("state")));
            }
        }
        return Optional.empty();
    }

    void opened(String symbol, int log, Instant since) {
        cql.execute(insertMarket.bind(symbol, log, since));
    }

    Optional<Market> market(String symbol) {
        return Optional.ofNullable(cql.execute(selectMarket.bind(symbol)).one())
                .map(row -> new Market(row.getInt("log"), row.getInstant("since")));
    }

    private PreparedStatement prepare(String statement) {
        return cql.prepare(SimpleStatement.newInstance(statement).setIdempotent(true));
    }

    private static ByteBuffer zip(EngineState state) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (GZIPOutputStream out = new GZIPOutputStream(bytes)) {
            out.write(JSON.writeValueAsBytes(state));
        } catch (IOException impossible) { // it writes to memory
            throw new UncheckedIOException(impossible);
        }
        return ByteBuffer.wrap(bytes.toByteArray());
    }

    private static EngineState unzip(ByteBuffer state) {
        try (GZIPInputStream in = new GZIPInputStream(new ByteArrayInputStream(getArray(state)))) {
            return JSON.readValue(in.readAllBytes(), EngineState.class);
        } catch (IOException damaged) {
            throw new UncheckedIOException(damaged);
        }
    }
}
