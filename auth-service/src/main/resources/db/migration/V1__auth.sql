CREATE TABLE users (
    username       VARCHAR(32)  NOT NULL PRIMARY KEY,
    password_hash  VARCHAR(100) NOT NULL,           -- BCrypt: salted and deliberately slow. Never the password.
    created_at     DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6)
) ENGINE = InnoDB;

-- The RSA key pair that signs tokens, as a JWK. Stored so that tokens survive a restart and several instances
-- sign with the same key. In production the private key belongs in a KMS or Vault, not in a table.
CREATE TABLE signing_keys (
    id          TINYINT     NOT NULL PRIMARY KEY,   -- always 1: one active key. Rotation would add more rows.
    jwk         TEXT        NOT NULL,
    created_at  DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6)
) ENGINE = InnoDB;
