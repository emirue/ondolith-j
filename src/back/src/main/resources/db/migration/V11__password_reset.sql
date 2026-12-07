-- Phase 1-E2: 비밀번호 재설정 토큰(원문 D30). 관리자 생성 링크와 1-E3 의 가입 링크(링크 방식)도 같은 표·같은 30분을 쓴다(1-E 스펙 6.1·EQ17).
-- 비밀번호 방식의 확인 토큰은 이 표가 아니라 1-E3 의 V12 email_verification_tokens 다.
CREATE TABLE password_reset_tokens (
    id         uuid        PRIMARY KEY DEFAULT gen_random_uuid(),
    -- 사용자를 지우면 토큰도 지운다(Phase 3 사용자 삭제)
    user_id    uuid        NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    -- SHA-256. 원문은 저장하지 않는다 — DB 덤프에서 살아 있는 링크가 나오지 않게
    token_hash bytea       NOT NULL UNIQUE CHECK (octet_length(token_hash) = 32),
    expires_at timestamptz NOT NULL,
    used_at    timestamptz,
    created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX password_reset_tokens_user_id_idx ON password_reset_tokens (user_id);

-- 타인 비밀번호 재설정 강제(A-402). 어떤 내장 역할에도 주지 않는다 — admin(superuser)만 갖는다(원문 D15).
INSERT INTO permissions (key, description) VALUES ('user.reset_password', '다른 사용자의 비밀번호를 비우고 재설정 메일을 보낸다');
