package com.stocks.ledger;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.testcontainers.mysql.MySQLContainer;

/**
 * Starts a throwaway MySQL 8.4 in Docker for the test, and @ServiceConnection points spring.datasource.* at it
 * automatically (random port, random credentials). Flyway then creates the schema exactly as in production.
 * Why not an in-memory H2 database? Because H2 doesn't lock rows, enforce CHECKs or detect deadlocks like MySQL.
 */
@TestConfiguration(proxyBeanMethods = false)
public class MySqlContainerConfig {

    @Bean
    @ServiceConnection
    MySQLContainer mysql() {
        return new MySQLContainer("mysql:8.4");
    }
}
