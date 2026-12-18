package com.stocks.auth;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.jwk.KeyUse;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.text.ParseException;
import java.util.UUID;

/**
 * Loads the RSA key pair, creating it on the very first start.
 *
 * Why RSA (asymmetric) and not a shared HMAC secret? With HMAC, every service that can VERIFY a token can also FORGE
 * one. With RSA only this service can sign; everyone else gets the public key, which can only verify.
 */
@Component
public class SigningKey {

    private final RSAKey key;

    public SigningKey(JdbcClient jdbc) throws JOSEException, ParseException {
        if (load(jdbc) == null) {
            RSAKey fresh = new RSAKeyGenerator(2048).keyUse(KeyUse.SIGNATURE)
                    .keyID(UUID.randomUUID().toString()).generate();
            // Two instances starting at once: the PRIMARY KEY lets one win, and both then load the winner's key.
            jdbc.sql("INSERT IGNORE INTO signing_keys (id, jwk) VALUES (1, :jwk)")
                    .param("jwk", fresh.toJSONString()).update();
        }
        this.key = RSAKey.parse(load(jdbc));
    }

    private static String load(JdbcClient jdbc) {
        return jdbc.sql("SELECT jwk FROM signing_keys WHERE id = 1").query(String.class).optional().orElse(null);
    }

    RSAKey full() {
        return key;
    }

    RSAKey publicPart() {
        return key.toPublicJWK();
    }
}
