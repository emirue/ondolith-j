-- Phase 2-D: 댓글 표와 게시판의 댓글 허용(스펙 docs/superpowers/specs/2026-12-07-phase2-boards-design.md 5.2, 원문 30 「comments」).
-- parent_id 는 NO ACTION 이다(RESTRICT 아님): 글을 지우면 post_id CASCADE 가 부모·자식 댓글을 같은 문장에서 지우는데, RESTRICT 는
--   그 순간에도 실패하고 NO ACTION 은 문장 끝까지 검사를 미뤄 통과한다. 그래서 자식 있는 댓글의 DELETE 만 23503 이고, 앱은 그때 툼스톤으로 바꾼다.
-- 깊이(답글은 한 단계)는 DB 가 막지 않는다 — 작성 문장의 부모 조건(같은 글 ∧ 최상위 ∧ 툼스톤 아님)이 막는다. parent_id 는 넣은 뒤 바뀌지 않는다.
-- 툼스톤은 body = '' 를 DB 가 강제한다 — 표시를 코드의 if 하나에 걸지 않는다. author_id 는 남긴다(A-308 의 분쟁 근거).
-- FK 둘에 이름을 단다: 작성의 23503 을 앱이 이름으로 가른다(글이 지워짐 404, 부모가 지워짐 422 — 2-D 계획 해석 7).
ALTER TABLE boards ADD COLUMN allow_comments boolean NOT NULL DEFAULT true;
CREATE TABLE comments (
    id         uuid        PRIMARY KEY DEFAULT gen_random_uuid(),
    post_id    uuid        NOT NULL CONSTRAINT comments_post_fk REFERENCES posts(id) ON DELETE CASCADE,
    parent_id  uuid        CONSTRAINT comments_parent_fk REFERENCES comments(id),
    author_id  uuid        REFERENCES users(id) ON DELETE SET NULL,
    body       text        NOT NULL CHECK (length(body) <= 2000),
    deleted_at timestamptz,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    CHECK (parent_id IS NULL OR parent_id <> id),
    CHECK (deleted_at IS NULL OR body = '')
);
CREATE INDEX comments_post_id_idx   ON comments (post_id, created_at);
CREATE INDEX comments_parent_id_idx ON comments (parent_id) WHERE parent_id IS NOT NULL;
CREATE INDEX comments_author_id_idx ON comments (author_id);
