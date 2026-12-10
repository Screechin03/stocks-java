package com.stocks.order.api;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.time.Duration;

import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Starts the WHOLE Spring application (every bean, the real engine thread) and drives it through HTTP using
 * MockMvc, which calls the controllers without opening a real network port. Slower than unit tests, but it
 * proves the wiring works: component scan, DI, validation, JSON, exception mapping, async engine updates.
 *
 * Each test uses its own symbol so tests don't trade with each other (the context is shared between tests).
 */
@SpringBootTest
@AutoConfigureMockMvc
class OrderApiIntegrationTest {

    @Autowired
    MockMvc mvc;

    private ResultActions placeOrder(String trader, String json) throws Exception {
        return mvc.perform(post("/api/orders")
                .header("X-Trader-Id", trader)
                .contentType(MediaType.APPLICATION_JSON)
                .content(json));
    }

    private long placeAndGetId(String trader, String json) throws Exception {
        String body = placeOrder(trader, json).andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString();
        return ((Number) JsonPath.read(body, "$.id")).longValue();
    }

    private void awaitStatus(String trader, long id, String expected) {
        await().atMost(Duration.ofSeconds(2)).untilAsserted(() ->
                mvc.perform(get("/api/orders/{id}", id).header("X-Trader-Id", trader))
                        .andExpect(jsonPath("$.status").value(expected)));
    }

    @Test
    void buyAndSellMatchEndToEnd() throws Exception {
        long sell = placeAndGetId("alice", """
                {"symbol":"TCS","side":"SELL","type":"LIMIT","price":"3500.00","quantity":10}""");
        long buy = placeAndGetId("bob", """
                {"symbol":"TCS","side":"BUY","type":"LIMIT","price":"3500.00","quantity":4}""");

        awaitStatus("bob", buy, "FILLED");
        awaitStatus("alice", sell, "PARTIALLY_FILLED");

        mvc.perform(get("/api/books/TCS"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.asks[0].price").value(3500.00))
                .andExpect(jsonPath("$.asks[0].quantity").value(6))
                .andExpect(jsonPath("$.bids").isEmpty());
    }

    @Test
    void placeReturns202WithLocationAndPendingStatus() throws Exception {
        placeOrder("alice", """
                {"symbol":"INFY","side":"BUY","type":"LIMIT","price":"1500.05","quantity":1}""")
                .andExpect(status().isAccepted())
                .andExpect(header().exists("Location"))
                .andExpect(jsonPath("$.status").value("PENDING_NEW"))
                .andExpect(jsonPath("$.price").value(1500.05));
    }

    @Test
    void cancelFlow() throws Exception {
        long id = placeAndGetId("carol", """
                {"symbol":"HDFCBANK","side":"BUY","type":"LIMIT","price":"1600.00","quantity":5}""");
        awaitStatus("carol", id, "OPEN");

        mvc.perform(delete("/api/orders/{id}", id).header("X-Trader-Id", "carol"))
                .andExpect(status().isAccepted());
        awaitStatus("carol", id, "CANCELLED");

        mvc.perform(delete("/api/orders/{id}", id).header("X-Trader-Id", "carol"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.title").value("Order not cancellable"));
    }

    @Test
    void anotherTradersOrderLooksNotFound() throws Exception {
        long id = placeAndGetId("alice", """
                {"symbol":"RELIANCE","side":"BUY","type":"LIMIT","price":"1.00","quantity":1}""");

        mvc.perform(get("/api/orders/{id}", id).header("X-Trader-Id", "mallory"))
                .andExpect(status().isNotFound());
    }

    @Test
    void shapeValidationFailsWith400ProblemDetail() throws Exception {
        placeOrder("alice", """
                {"symbol":"","side":"BUY","type":"LIMIT","price":"100","quantity":0}""")
                .andExpect(status().isBadRequest())
                .andExpect(header().string("Content-Type", MediaType.APPLICATION_PROBLEM_JSON_VALUE));
    }

    @Test
    void businessRuleFailsWith400AndExplains() throws Exception {
        placeOrder("alice", """
                {"symbol":"RELIANCE","side":"BUY","type":"LIMIT","price":"100.03","quantity":1}""")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.title").value("Order rejected"))
                .andExpect(jsonPath("$.detail").value("price must be a multiple of ₹0.05 (tick size)"));
    }

    @Test
    void missingTraderHeaderIs400() throws Exception {
        mvc.perform(post("/api/orders").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void depthLevelsAreRangeChecked() throws Exception {
        mvc.perform(get("/api/books/TCS").param("levels", "500"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void actuatorHealthIsUp() throws Exception {
        mvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));
    }
}
