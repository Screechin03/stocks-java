package com.stocks.agent.memory;

import com.datastax.oss.driver.api.core.CqlSession;
import com.stocks.agent.core.Cassandra;
import com.datastax.oss.driver.api.core.type.DataTypes;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.ai.vectorstore.cassandra.CassandraVectorStore;
import org.springframework.ai.vectorstore.cassandra.CassandraVectorStore.SchemaColumn;
import org.springframework.ai.vectorstore.cassandra.CassandraVectorStore.SchemaColumnTags;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Builds the Cassandra vector store on first use instead of at startup, on the shared session. Spring AI's own auto-configuration would
 * connect while the service starts, and stop it from starting without a key or without Cassandra. Memory is an
 * extra: the agents work without it, so it must never be the reason they don't.
 */
@Configuration
class MemoryConfig {

    private static final Logger log = LoggerFactory.getLogger(MemoryConfig.class);

    @Bean(destroyMethod = "close")
    Lazy store(ObjectProvider<EmbeddingModel> embeddings, Cassandra cassandra, @Value("${agents.memory.table}") String table) {
        return new Lazy(() -> {
            EmbeddingModel model = embeddings.getIfAvailable();
            if (model == null) return null;
            log.info("research memory: Cassandra {}.{}", cassandra.keyspace(), table);
            return build(model, cassandra.session(), cassandra.keyspace(), table);
        });
    }

    /** The store's shape, in one place: production and the live test build exactly the same table. */
    static CassandraVectorStore build(EmbeddingModel model, CqlSession session, String keyspace, String table) {
        return CassandraVectorStore.builder(model).session(session).keyspace(keyspace).table(table)
                .addMetadataColumns(
                        new SchemaColumn("symbol", DataTypes.TEXT),
                        new SchemaColumn("period", DataTypes.TEXT),
                        new SchemaColumn("at", DataTypes.BIGINT),
                        new SchemaColumn("seen_to", DataTypes.BIGINT, SchemaColumnTags.INDEXED), // the point-in-time filter
                        new SchemaColumn("unseen_to", DataTypes.BIGINT),
                        new SchemaColumn("held_up", DataTypes.BOOLEAN),
                        new SchemaColumn("unseen_gain", DataTypes.DOUBLE),
                        new SchemaColumn("unseen_held", DataTypes.DOUBLE),
                        new SchemaColumn("chosen", DataTypes.TEXT))
                .initializeSchema(true) // keyspace, table and the SAI indexes, if missing
                .build();
    }

    @Bean
    Memory memory(Lazy store) {
        return new Memory(store);
    }

    /** Made once, on first success; a failure (Cassandra down) is retried on the next use. */
    static final class Lazy implements java.util.function.Supplier<VectorStore>, AutoCloseable {
        private final java.util.function.Supplier<VectorStore> make;
        private volatile VectorStore made;

        Lazy(java.util.function.Supplier<VectorStore> make) {
            this.make = make;
        }

        @Override
        public synchronized VectorStore get() {
            if (made == null) made = make.get();
            return made;
        }

        @Override
        public void close() {
            // The store borrows the shared session; Cassandra closes it.
        }
    }
}
