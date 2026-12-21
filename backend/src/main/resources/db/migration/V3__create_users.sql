
CREATE TABLE users (
                       id UUID PRIMARY KEY,
                       name VARCHAR(160) NOT NULL,
                       email VARCHAR(255) NOT NULL,
                       password_hash VARCHAR(255) NOT NULL,
                       active BOOLEAN NOT NULL DEFAULT TRUE,
                       email_verified BOOLEAN NOT NULL DEFAULT FALSE,
                       created_at TIMESTAMPTZ NOT NULL,
                       updated_at TIMESTAMPTZ NOT NULL,
                       CONSTRAINT users_email_unique UNIQUE (email)
);

CREATE UNIQUE INDEX users_email_lower_unique
    ON users (LOWER(email));
