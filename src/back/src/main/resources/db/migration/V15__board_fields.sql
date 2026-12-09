-- Phase 2-C: 게시판 커스텀 필드 정의와 글의 값(스펙 docs/superpowers/specs/2026-12-07-phase2-boards-design.md 4.2, 원문 30 「board_fields」).
-- 예약 키(id·title·body·author_id·board_id)는 DB 로 막지 않는다 — 정의 검사(BoardFieldsController)의 몫이다(원문 30).
-- custom_fields 에 GIN 을 두지 않는다 — 커스텀 필드로 정렬·필터·검색하지 않는다(결정 BQ4, 원문 30).
-- 총량 두 CHECK 에 이름을 단다: PG 가 잰 jsonb 텍스트 바이트로 넘으면 앱이 그 이름의 23514 를 422 로 바꾼다(2-C 계획 해석 5).
CREATE TABLE board_fields (
    id           uuid        PRIMARY KEY DEFAULT gen_random_uuid(),
    board_id     uuid        NOT NULL REFERENCES boards(id) ON DELETE CASCADE,
    key          text        NOT NULL CHECK (key ~ '^[a-z][a-z0-9_]{0,31}$'),
    label        text        NOT NULL CHECK (length(label) BETWEEN 1 AND 100),
    field_type   text        NOT NULL CHECK (field_type IN ('text', 'textarea', 'number', 'select', 'checkbox', 'multiselect', 'date', 'url')),
    is_required  boolean     NOT NULL DEFAULT false,
    show_in_list boolean     NOT NULL DEFAULT false,
    options      jsonb       NOT NULL DEFAULT '[]',
    sort_order   integer     NOT NULL DEFAULT 0,
    created_at   timestamptz NOT NULL DEFAULT now(),
    updated_at   timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT board_fields_key_uniq UNIQUE (board_id, key),
    CONSTRAINT board_fields_options_shape CHECK (jsonb_typeof(options) = 'array' AND octet_length(options::text) <= 4096),
    CONSTRAINT board_fields_options_when CHECK ((field_type IN ('select', 'multiselect')) = (options <> '[]'::jsonb))
);
ALTER TABLE posts ADD COLUMN custom_fields jsonb NOT NULL DEFAULT '{}'
    CONSTRAINT posts_custom_fields_shape CHECK (jsonb_typeof(custom_fields) = 'object' AND octet_length(custom_fields::text) <= 16384);
