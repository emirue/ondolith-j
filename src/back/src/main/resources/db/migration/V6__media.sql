-- Phase 1-C3: 페이지 사진(스펙 docs/superpowers/specs/2026-11-25-phase1c3-media-design.md 5절). 원문 D30:764 에서 썸네일 열과 gif 를 뺐다.
-- post_id·page_id 가 없다 — 사진은 글보다 먼저 생긴다. 글이 본문 HTML 로 사진(/api/media/{id})을 가리킨다.
-- stored_path CHECK 가 서빙 경로 조작의 마지막 둑이다(서빙은 이 열로만 경로를 만든다).
CREATE TABLE media (
    id          uuid        PRIMARY KEY,
    uploader_id uuid        REFERENCES users(id) ON DELETE SET NULL,
    stored_path text        NOT NULL UNIQUE CHECK (stored_path ~ '^media/[0-9]{4}/[0-9]{2}/[0-9a-f-]{36}$'),
    mime_type   text        NOT NULL CHECK (mime_type IN ('image/jpeg', 'image/png')),
    width       integer     NOT NULL CHECK (width > 0),
    height      integer     NOT NULL CHECK (height > 0),
    byte_size   bigint      NOT NULL CHECK (byte_size > 0),
    created_at  timestamptz NOT NULL DEFAULT now()
);
