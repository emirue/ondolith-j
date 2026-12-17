-- 사이트 확장의 앱 키(docs/superpowers/specs/2026-12-17-site-extension.md 2.5, 원문 30-data-model 「Phase 6 — 사이트 확장의 앱 키」).
-- 코어만 쓰는 설치에도 빈 표로 생긴다. 키 원문은 저장하지 않는다 — 32바이트 난수의 SHA-256 이다(A-213 발급 응답에서 한 번만 보인다).
CREATE TABLE api_keys (
    id           uuid        PRIMARY KEY DEFAULT gen_random_uuid(),
    name         text        NOT NULL CHECK (char_length(name) BETWEEN 1 AND 60),
    key_hash     bytea       NOT NULL UNIQUE CHECK (octet_length(key_hash) = 32),
    -- 발급한 관리자가 지워져도 키는 남는다
    created_by   uuid        REFERENCES users(id) ON DELETE SET NULL,
    created_at   timestamptz NOT NULL DEFAULT now(),
    -- 1분에 한 번만 고친다(앱 요청마다 쓰기가 생기지 않게)
    last_used_at timestamptz,
    -- 폐기는 행을 지우지 않고 시각을 적는다. 폐기한 키는 없는 키와 같다(401)
    revoked_at   timestamptz
);
