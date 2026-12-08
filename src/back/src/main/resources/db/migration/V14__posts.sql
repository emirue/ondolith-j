-- Phase 2-B: 글 표와 게시판의 비밀글 허용(스펙 docs/superpowers/specs/2026-12-07-phase2-boards-design.md 3.2).
-- body 는 body_html 의 평문이다(BQ6) — 검색 벡터와 평문 상한이 이것을 본다. 커스텀 필드(V15)·표지(V17)는 그 단계가 더한다.
ALTER TABLE boards ADD COLUMN allow_secret boolean NOT NULL DEFAULT false;
CREATE TABLE posts (
    id            uuid        PRIMARY KEY DEFAULT gen_random_uuid(),
    board_id      uuid        NOT NULL REFERENCES boards(id) ON DELETE CASCADE,
    author_id     uuid        REFERENCES users(id) ON DELETE SET NULL,
    title         text        NOT NULL CHECK (length(title) BETWEEN 1 AND 200),
    body          text        NOT NULL CHECK (length(body) <= 50000),
    body_html     text        NOT NULL CHECK (length(body_html) <= 200000),
    status        text        NOT NULL DEFAULT 'published' CHECK (status IN ('published', 'hidden')),
    is_pinned     boolean     NOT NULL DEFAULT false,
    is_secret     boolean     NOT NULL DEFAULT false,
    view_count    integer     NOT NULL DEFAULT 0 CHECK (view_count >= 0),
    -- 2인자 to_tsvector 와 title || ' ' || body 는 원문 30 「전문검색」 실측 그대로다(2-F 가 쓴다)
    search_vector tsvector    GENERATED ALWAYS AS (to_tsvector('simple'::regconfig, title || ' ' || body)) STORED,
    created_at    timestamptz NOT NULL DEFAULT now(),
    updated_at    timestamptz NOT NULL DEFAULT now()
);
-- 공개 목록: 정렬 키마다 발행 글 부분 인덱스(BQ4 — 기본 방향만). INCLUDE 는 비밀글 술어가 표를 읽지 않게(스펙 9절 S-19).
CREATE INDEX posts_board_pub_created_idx ON posts (board_id, is_pinned DESC, created_at DESC, id DESC) INCLUDE (is_secret, author_id) WHERE status = 'published';
CREATE INDEX posts_board_pub_views_idx   ON posts (board_id, is_pinned DESC, view_count DESC, id DESC) INCLUDE (is_secret, author_id) WHERE status = 'published';
CREATE INDEX posts_board_pub_title_idx   ON posts (board_id, is_pinned DESC, title, id) INCLUDE (is_secret, author_id) WHERE status = 'published';
CREATE INDEX posts_board_idx     ON posts (board_id, created_at DESC, id DESC);   -- FK + A-307(2-F, 숨긴 글 포함)
CREATE INDEX posts_author_id_idx ON posts (author_id);                           -- FK(SET NULL)
CREATE INDEX posts_search_idx    ON posts USING GIN (search_vector);             -- 2-F 가 쓴다(BQ28)
