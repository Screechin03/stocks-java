package com.stocks.ledger;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "spring.kafka.listener.auto-startup=false",
        "spring.kafka.admin.auto-create=false"})
@AutoConfigureMockMvc
@Import(MySqlContainerConfig.class)
class MeApiTest {

    @Autowired MockMvc mvc;

    @Test
    void noTokenIs401() throws Exception {
        mvc.perform(get("/api/me/portfolio")).andExpect(status().isUnauthorized());
    }

    @Test
    void welcomeCashIsCreditedOnceToTheTokensSubject() throws Exception {
        for (int i = 0; i < 2; i++) {
            mvc.perform(post("/api/me/welcome").with(jwt().jwt(j -> j.subject("newbie"))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.trader").value("newbie"))
                    .andExpect(jsonPath("$.cashAvailable").value(100_000_000));
        }
        mvc.perform(get("/api/me/portfolio").with(jwt().jwt(j -> j.subject("someone-else"))))
                .andExpect(jsonPath("$.cashAvailable").value(0));
    }
}
