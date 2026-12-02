-- Vincula eventos opcionais a uma conta de organizador e adiciona arquivamento.
-- Cada evento pertence exclusivamente ao modo rápido (admin_token != null, owner_id == null)
-- ou ao modo gerenciado por conta (owner_id != null, admin_token == null).
ALTER TABLE event ADD COLUMN owner_id UUID;
ALTER TABLE event ADD COLUMN archived_at TIMESTAMP WITH TIME ZONE;

ALTER TABLE event ADD CONSTRAINT fk_event_owner
    FOREIGN KEY (owner_id) REFERENCES account (id) ON DELETE CASCADE;

ALTER TABLE event ALTER COLUMN admin_token DROP NOT NULL;

ALTER TABLE event ADD CONSTRAINT ck_event_mode_exclusive
    CHECK ((owner_id IS NULL AND admin_token IS NOT NULL)
        OR (owner_id IS NOT NULL AND admin_token IS NULL));

CREATE INDEX idx_event_owner ON event (owner_id);
