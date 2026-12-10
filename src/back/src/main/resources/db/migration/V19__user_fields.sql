-- Phase 2-G: 회원 프로필 항목 정의와 회원의 값(스펙 docs/superpowers/specs/2026-12-07-phase2-boards-design.md 8.2, 원문 30 「user_fields」).
-- 예약 키(id·email·password·display_name·is_active·is_admin·email_verified_at·custom_fields)는 DB 로 막지 않는다 — 정의 검사의 몫이다.
-- custom_fields 에 GIN 을 두지 않는다 — 회원 값으로 찾지 않는다. show_in_list 칸이 없다 — A-401 목록 열을 두지 않는다(S-20).
-- 새 표라 모양 CHECK 와 선택형 ⇔ 선택지 CHECK 를 바로 건다(S-21). 제약에 이름을 단다 — 앱이 이름으로 23514 를 422 로 바꾼다.
CREATE TABLE user_fields (
    id          uuid        PRIMARY KEY DEFAULT gen_random_uuid(),
    key         text        NOT NULL CHECK (key ~ '^[a-z][a-z0-9_]{0,31}$'),
    label       text        NOT NULL CHECK (length(label) BETWEEN 1 AND 100),
    field_type  text        NOT NULL CHECK (field_type IN ('text', 'textarea', 'number', 'select', 'checkbox', 'multiselect', 'date', 'url')),
    is_required boolean     NOT NULL DEFAULT false,
    options     jsonb       NOT NULL DEFAULT '[]',
    sort_order  integer     NOT NULL DEFAULT 0,
    created_at  timestamptz NOT NULL DEFAULT now(),
    updated_at  timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT user_fields_key_uniq UNIQUE (key),
    CONSTRAINT user_fields_options_shape CHECK (jsonb_typeof(options) = 'array' AND octet_length(options::text) <= 4096),
    CONSTRAINT user_fields_options_when CHECK ((field_type IN ('select', 'multiselect')) = (options <> '[]'::jsonb))
);
ALTER TABLE users ADD COLUMN custom_fields jsonb NOT NULL DEFAULT '{}'
    CONSTRAINT users_custom_fields_shape CHECK (jsonb_typeof(custom_fields) = 'object' AND octet_length(custom_fields::text) <= 16384);
