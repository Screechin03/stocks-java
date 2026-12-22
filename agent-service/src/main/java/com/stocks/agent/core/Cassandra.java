package com.stocks.agent.core;

import com.datastax.oss.driver.api.core.CqlSession;
import com.datastax.oss.driver.api.core.cql.SimpleStatement;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.net.InetSocketAddress;
import java.time.Duration;

/**
 * One connection to Cassandra for the whole service (the research memory and the skills profile), opened on first
 * use instead of at startup. Spring Boot's own auto-configuration would connect while the service starts, and stop
 * it from starting while Cassandra is down; here the agents start anyway, and whatever needs Cassandra says so.
 *
 * A CqlSession is heavy (a connection pool per node, the cluster's topology) and thread-safe: open one, share it.
 */
@Component
public class Cassandra implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(Cassandra.class);

    private final String host;
    private final int port;
    private final String datacenter;
    private final String keyspace;
    private volatile CqlSession session;

    public Cassandra(@Value("${agents.cassandra.contact-point}") String contactPoint,
                     @Value("${agents.cassandra.local-datacenter}") String datacenter,
                     @Value("${agents.cassandra.keyspace}") String keyspace) {
        String[] hostPort = contactPoint.split(":");
        this.host = hostPort[0];
        this.port = Integer.parseInt(hostPort[1]);
        this.datacenter = datacenter;
        this.keyspace = keyspace;
    }

    /** Opened once, on first success; a failure (Cassandra down) is retried on the next call. */
    public synchronized CqlSession session() {
        if (session == null) {
            session = CqlSession.builder().addContactPoint(new InetSocketAddress(host, port)).withLocalDatacenter(datacenter).build();
            // One copy of each row: this is a single-node practice cluster. Production would use NetworkTopologyStrategy, 3 copies.
            session.execute(schema("CREATE KEYSPACE IF NOT EXISTS " + keyspace
                    + " WITH replication = {'class': 'SimpleStrategy', 'replication_factor': 1}"));
            log.info("Cassandra {}:{} connected, keyspace {}", host, port, keyspace);
        }
        return session;
    }

    public String keyspace() {
        return keyspace;
    }

    /** Schema changes wait until every node agrees on the new schema: far longer than the driver's 2 second default. */
    public static SimpleStatement schema(String cql) {
        return SimpleStatement.newInstance(cql).setTimeout(Duration.ofSeconds(30));
    }

    @Override
    public synchronized void close() {
        if (session != null) session.close();
    }
}
