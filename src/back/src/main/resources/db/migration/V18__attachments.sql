-- Phase 2-E2 첨부(스펙 6.2). 글마다 10개·한 파일 20 MiB 는 처리기가 본다(글 행 잠금 안의 count, 요청 크기 필터).
-- stored_path 는 서버가 만든 uuid 뿐이고 확장자가 없다 — 원본 이름은 경로에 닿지 않는다(CHECK 가 ../·확장자·다른 갈래를 막는다).
-- mime_type 은 대조표(결정 BQ23)가 확장자마다 정한 저장 MIME 이다 — 브라우저가 선언한 값이 아니다.
ALTER TABLE boards ADD COLUMN allow_attachments boolean NOT NULL DEFAULT false;
CREATE TABLE attachments (
    id            uuid        PRIMARY KEY DEFAULT gen_random_uuid(),
    post_id       uuid        NOT NULL REFERENCES posts(id) ON DELETE CASCADE,
    stored_path   text        NOT NULL UNIQUE CHECK (stored_path ~ '^attachments/[0-9]{4}/[0-9]{2}/[0-9a-f-]{36}$'),
    original_name text        NOT NULL CHECK (length(original_name) BETWEEN 1 AND 255),
    mime_type     text        NOT NULL CHECK (length(mime_type) <= 128),
    byte_size     bigint      NOT NULL CHECK (byte_size > 0),
    created_at    timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX attachments_post_id_idx ON attachments (post_id, created_at);
