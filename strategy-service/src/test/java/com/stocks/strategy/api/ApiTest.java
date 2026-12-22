package com.stocks.strategy.api;

import com.stocks.strategy.Bar;
import com.stocks.strategy.live.Exchange;
import com.stocks.strategy.live.Exchange.Listed;
import com.stocks.strategy.past.PastPrices.Source;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;

import java.util.List;
import java.util.Optional;
import java.util.stream.IntStream;

import static org.hamcrest.Matchers.hasSize;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = "live.every-ms=3600000")
@AutoConfigureMockMvc
@Testcontainers
class ApiTest {

    @Container
    @ServiceConnection
    static final MySQLContainer MYSQL = new MySQLContainer("mysql:8.4");

    @Autowired MockMvc mvc;
    @MockitoBean Exchange exchange;
    @MockitoBean Source source;

    @BeforeEach
    void setUp() {
        when(exchange.find(anyString())).thenReturn(Optional.empty());
        when(exchange.find("TCS")).thenReturn(Optional.of(new Listed("TCS", null)));
        when(source.load(eq("TCS.NS"), any())).thenReturn(IntStream.range(0, 300)
                .mapToObj(i -> bar(i, Math.round(3_500_00 + 300_00 * Math.sin(i / 20.0)))).toList());
    }

    private static Bar bar(int day, long price) {
        return new Bar(day * 86_400L, price, price + 100, price - 100, price);
    }

    private static MockHttpServletRequestBuilder ask(String path, String body) {
        return post(path).contentType(MediaType.APPLICATION_JSON).content(body).with(jwt().jwt(j -> j.subject("asha")));
    }

    @Test
    void backtestsARuleAndShowsTheWholeCourse() throws Exception {
        mvc.perform(ask("/api/backtests", """
                        {"symbol":"TCS","period":"FIVE_YEARS","rule":{"type":"CROSSOVER","fast":5,"slow":20},"budgetPaise":10000000}"""))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.course.worth", hasSize(300)))
                .andExpect(jsonPath("$.rounds[0].shares").isNumber())
                .andExpect(jsonPath("$.parts", hasSize(2)));
        mvc.perform(ask("/api/backtests/landscape", """
                        {"symbol":"TCS","period":"FIVE_YEARS","rule":"DIP","budgetPaise":10000000}"""))
                .andExpect(status().isOk()).andExpect(jsonPath("$.gains", hasSize(14)));
    }

    @Test
    void explainsWhatIsWrong() throws Exception {
        mvc.perform(ask("/api/backtests", """
                        {"symbol":"TCS","period":"FIVE_YEARS","rule":{"type":"CROSSOVER","fast":20,"slow":5},"budgetPaise":10000000}"""))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("The short average must be shorter than the long one"));
        mvc.perform(ask("/api/backtests", """
                        {"symbol":"TCS","period":"FIVE_YEARS","rule":{"type":"RUN_MY_CODE","code":"x"},"budgetPaise":10000000}"""))
                .andExpect(status().isBadRequest());
        mvc.perform(ask("/api/strategies", """
                        {"symbol":"NOPE","seconds":5,"rule":{"type":"DIP","average":20,"percent":1},"budgetPaise":10000000}"""))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/strategies")).andExpect(status().isUnauthorized());
    }

    @Test
    void startsShowsAndStopsOnlyYourOwn() throws Exception {
        mvc.perform(ask("/api/strategies", """
                        {"symbol":"TCS","seconds":5,"rule":{"type":"DIP","average":20,"percent":0.5},"budgetPaise":10000000}"""))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.status").value("RUNNING"))
                .andExpect(jsonPath("$.rule.percent").value(0.5));
        String mine = mvc.perform(get("/api/strategies").with(jwt().jwt(j -> j.subject("asha")))).andReturn().getResponse().getContentAsString();
        int id = com.jayway.jsonpath.JsonPath.read(mine, "$[0].id");
        mvc.perform(get("/api/strategies").with(jwt().jwt(j -> j.subject("ben")))).andExpect(jsonPath("$", hasSize(0)));
        mvc.perform(delete("/api/strategies/" + id).with(jwt().jwt(j -> j.subject("ben")))).andExpect(status().isNotFound());
        mvc.perform(delete("/api/strategies/" + id).with(jwt().jwt(j -> j.subject("asha")))).andExpect(status().isNoContent());
    }
}
