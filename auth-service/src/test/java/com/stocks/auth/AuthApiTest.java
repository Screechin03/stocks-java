package com.stocks.auth;

import com.jayway.jsonpath.JsonPath;
import com.nimbusds.jose.crypto.RSASSAVerifier;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jwt.SignedJWT;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.testcontainers.mysql.MySQLContainer;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Import(AuthApiTest.MySql.class)
class AuthApiTest {

    @TestConfiguration(proxyBeanMethods = false)
    static class MySql {
        @Bean
        @ServiceConnection
        MySQLContainer mysql() {
            return new MySQLContainer("mysql:8.4");
        }
    }

    @Autowired MockMvc mvc;
    @Autowired JdbcClient jdbc;

    private ResultActions call(String path, String user, String password) throws Exception {
        return mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"%s\",\"password\":\"%s\"}".formatted(user, password)));
    }

    private String body(ResultActions r) throws Exception {
        return r.andReturn().getResponse().getContentAsString();
    }

    @Test
    void issuedTokenVerifiesWithThePublishedPublicKey() throws Exception {
        String token = JsonPath.read(body(call("/auth/register", "alice", "correct-horse").andExpect(status().isCreated())),
                "$.accessToken");
        String jwks = body(mvc.perform(get("/.well-known/jwks.json")));

        SignedJWT jwt = SignedJWT.parse(token);
        assertTrue(jwt.verify(new RSASSAVerifier(JWKSet.parse(jwks).getKeyByKeyId(jwt.getHeader().getKeyID()).toRSAKey())));
        assertEquals("alice", jwt.getJWTClaimsSet().getSubject());
        assertEquals("stocks-auth", jwt.getJWTClaimsSet().getIssuer());
        assertFalse(jwks.contains("\"d\""), "\"d\" is the PRIVATE part of the key: it must never be published");
    }

    @Test
    void loginChecksThePasswordAndGivesNothingAway() throws Exception {
        call("/auth/register", "bob", "correct-horse").andExpect(status().isCreated());

        call("/auth/login", "bob", "correct-horse").andExpect(status().isOk());
        String wrongPassword = body(call("/auth/login", "bob", "wrong-horse").andExpect(status().isUnauthorized()));
        String unknownUser = body(call("/auth/login", "nobody", "wrong-horse").andExpect(status().isUnauthorized()));
        assertEquals(wrongPassword, unknownUser);
    }

    @Test
    void passwordsAreStoredHashed() throws Exception {
        call("/auth/register", "carol", "correct-horse").andExpect(status().isCreated());
        String stored = jdbc.sql("SELECT password_hash FROM users WHERE username = 'carol'").query(String.class).single();
        assertTrue(stored.startsWith("$2a$10$"));
    }

    @Test
    void badAndTakenNamesAreRefused() throws Exception {
        call("/auth/register", "dave", "correct-horse").andExpect(status().isCreated());
        call("/auth/register", "dave", "another-one").andExpect(status().isConflict());
        call("/auth/register", "bot-evil", "correct-horse").andExpect(status().isConflict());
        call("/auth/register", "x", "correct-horse").andExpect(status().isBadRequest());
        call("/auth/register", "erin", "short").andExpect(status().isBadRequest());
    }
}
