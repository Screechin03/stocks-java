package com.stocks.auth;

import com.nimbusds.jose.jwk.JWKSet;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;

@RestController
public class AuthController {

    private final Accounts accounts;
    private final JwtEncoder encoder;
    private final SigningKey key;
    private final String issuer;
    private final Duration ttl;

    public AuthController(Accounts accounts, JwtEncoder encoder, SigningKey key,
                          @Value("${auth.issuer}") String issuer, @Value("${auth.token-ttl}") Duration ttl) {
        this.accounts = accounts;
        this.encoder = encoder;
        this.key = key;
        this.issuer = issuer;
        this.ttl = ttl;
    }

    /** BCrypt only looks at the first 72 bytes, so longer passwords would give a false sense of security. */
    public record Credentials(
            @NotNull @Pattern(regexp = "[a-z0-9_-]{3,20}", message = "3-20 characters: a-z, 0-9, - or _") String username,
            @NotNull @Size(min = 8, max = 72, message = "8-72 characters") String password) {
    }

    public record Token(String accessToken, Instant expiresAt, String username) {
    }

    @PostMapping("/auth/register")
    public ResponseEntity<?> register(@Valid @RequestBody Credentials c) {
        if (!accounts.register(c.username(), c.password())) {
            return problem(HttpStatus.CONFLICT, "Name taken", "That name is taken. Try another one.");
        }
        return ResponseEntity.status(HttpStatus.CREATED).body(issue(c.username()));
    }

    /** One message for "unknown user" and "wrong password": don't help anyone find valid usernames. */
    @PostMapping("/auth/login")
    public ResponseEntity<?> login(@Valid @RequestBody Credentials c) {
        if (!accounts.passwordMatches(c.username(), c.password())) {
            return problem(HttpStatus.UNAUTHORIZED, "Login failed", "Wrong name or password.");
        }
        return ResponseEntity.ok(issue(c.username()));
    }

    /**
     * The public key(s), in the standard JWKS format. Other services fetch this once, cache it, and then verify
     * tokens without ever calling us: that's why a JWT system keeps working while auth-service is down.
     */
    @GetMapping("/.well-known/jwks.json")
    public Map<String, Object> publicKeys() {
        return new JWKSet(key.publicPart()).toJSONObject();
    }

    private Token issue(String username) {
        Instant now = Instant.now();
        Instant expires = now.plus(ttl);
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuer(issuer).subject(username).issuedAt(now).expiresAt(expires).build();
        return new Token(encoder.encode(JwtEncoderParameters.from(claims)).getTokenValue(), expires, username);
    }

    private static ResponseEntity<ProblemDetail> problem(HttpStatus status, String title, String detail) {
        ProblemDetail pd = ProblemDetail.forStatusAndDetail(status, detail);
        pd.setTitle(title);
        return ResponseEntity.status(status).body(pd);
    }
}
