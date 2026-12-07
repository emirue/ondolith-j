-- Phase 2-A1: 게시판 표와 게시판 범위 부여(스펙 docs/superpowers/specs/2026-12-07-phase2-boards-design.md 2.2).
-- 게시판 표에 권한 칸이 없고 프리셋 이름을 저장하지 않는다 — 누가 읽는가의 출처는 role_permissions 하나다(원문 D15 2.4).
-- skin 은 형식만 CHECK 하고 허용 목록은 코드(PageTemplates)다(pages.template 과 같은 규칙).
CREATE TABLE boards (
    id         uuid        PRIMARY KEY DEFAULT gen_random_uuid(),
    slug       text        NOT NULL UNIQUE CHECK (length(slug) <= 64 AND slug ~ '^[a-z0-9][a-z0-9-]*$'),
    name       text        NOT NULL CHECK (length(name) BETWEEN 1 AND 100),
    skin       text        NOT NULL DEFAULT 'default' CHECK (length(skin) <= 64 AND skin ~ '^[a-z][a-z0-9-]*$'),
    per_page   integer     NOT NULL DEFAULT 20 CHECK (per_page BETWEEN 1 AND 100),
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now()
);

-- board_id NULL = 전 게시판(전역), X = 게시판 X 한정. 기존 부여 행은 NULL(전역)로 남는다. 게시판을 지우면 범위 부여도 간다.
-- 범위 부여는 Permission.scoped() 인 여섯에만 — 다른 표를 보는 CHECK 를 쓸 수 없어 앱 불변식이다(부여 처리기·프리셋이 지킨다).
ALTER TABLE role_permissions ADD COLUMN board_id uuid REFERENCES boards(id) ON DELETE CASCADE;
-- V2 의 (role_id, permission_id) 를 같은 이름으로 바꾼다. NULLS NOT DISTINCT 라 같은 전역 부여도 둘이 될 수 없다(PostgreSQL 15 이상).
ALTER TABLE role_permissions DROP CONSTRAINT role_permissions_uniq;
ALTER TABLE role_permissions ADD CONSTRAINT role_permissions_uniq
    UNIQUE NULLS NOT DISTINCT (role_id, permission_id, board_id);
CREATE INDEX role_permissions_board_id_idx ON role_permissions (board_id) WHERE board_id IS NOT NULL;

INSERT INTO permissions (key, description) VALUES
    ('board.view', '게시판 정의를 본다'),
    ('board.manage', '게시판을 만들고 고치고 지운다'),
    ('post.read', '글 목록과 본문을 읽는다'),
    ('post.write', '글을 쓴다'),
    ('post.moderate', '남의 글을 고치고 지우고 옮긴다'),
    ('post.read_secret', '비밀글을 읽는다'),
    ('comment.write', '댓글을 쓴다'),
    ('comment.moderate', '남의 댓글을 고치고 지운다');

-- D15 2.5 의 ● 칸(전역): editor 는 board.manage 를 뺀 일곱, operator 는 여덟.
-- anonymous·member 의 ◐(게시판 범위)는 게시판을 만들 때 프리셋이 넣는다 — 여기서는 넣지 않는다.
INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id FROM roles r, permissions p
WHERE p.key IN ('board.view', 'board.manage', 'post.read', 'post.write', 'post.moderate', 'post.read_secret',
                'comment.write', 'comment.moderate')
  AND (r.key = 'operator' OR (r.key = 'editor' AND p.key <> 'board.manage'));
