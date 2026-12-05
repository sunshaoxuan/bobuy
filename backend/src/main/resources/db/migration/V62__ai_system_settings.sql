-- Core owns this additive singleton migration. Both Core and AI read the shared table.
CREATE TABLE bb_ai_system_settings (
 id integer PRIMARY KEY CHECK (id = 1),
 revision bigint NOT NULL,
 endpoint varchar(2048) NOT NULL,
 model varchar(255) NOT NULL,
 encrypted_api_key text,
 key_id varchar(40),
 updated_by bigint,
 updated_at timestamptz
);
INSERT INTO bb_ai_system_settings(id, revision, endpoint, model)
VALUES (1, 0, '', '') ON CONFLICT (id) DO NOTHING;
