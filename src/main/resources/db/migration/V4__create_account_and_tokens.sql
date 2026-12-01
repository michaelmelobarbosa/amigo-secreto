-- Contas de organizador e tokens de verificação de e-mail / recuperação de senha.
-- Os tokens são armazenados apenas como hash SHA-256 (nunca em texto claro).
CREATE TABLE account (
    id UUID PRIMARY KEY,
    name VARCHAR(80) NOT NULL,
    email VARCHAR(254) NOT NULL,
    password_hash VARCHAR(255) NOT NULL,
    email_verified_at TIMESTAMP WITH TIME ZONE,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT uk_account_email UNIQUE (email)
);

CREATE TABLE account_token (
    id UUID PRIMARY KEY,
    account_id UUID NOT NULL,
    type VARCHAR(30) NOT NULL,
    token_hash VARCHAR(64) NOT NULL,
    expires_at TIMESTAMP WITH TIME ZONE NOT NULL,
    used_at TIMESTAMP WITH TIME ZONE,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT fk_account_token_account FOREIGN KEY (account_id)
        REFERENCES account (id) ON DELETE CASCADE,
    CONSTRAINT uk_account_token_hash UNIQUE (token_hash),
    CONSTRAINT ck_account_token_type CHECK (type IN ('EMAIL_VERIFY', 'PASSWORD_RESET'))
);

-- Índice para consultar o último token e os limites de envio por conta e tipo.
CREATE INDEX idx_account_token_account_type_created
    ON account_token (account_id, type, created_at);
