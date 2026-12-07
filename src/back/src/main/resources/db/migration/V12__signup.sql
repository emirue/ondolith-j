-- Phase 1-E3: 사용자 목록(A-401)의 정렬과 같다. 가입이 열려 행이 늘 때를 대비한다(1-B2 스펙)
CREATE INDEX users_created_at_id_idx ON users (created_at DESC, id);

-- 비밀번호 방식 가입의 이메일 확인 토큰(원문 D30). 재설정 표(V11)와 모양이 같고 만료(24시간)가 다르다.
-- 표를 나누는 이유: 이 토큰은 비밀번호 없이는 쓸 수 없다. 재설정 표에 두면 비밀번호를 정하는 링크(P-105)가 된다
CREATE TABLE email_verification_tokens (
    id         uuid        PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id    uuid        NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    token_hash bytea       NOT NULL UNIQUE CHECK (octet_length(token_hash) = 32),
    expires_at timestamptz NOT NULL,
    used_at    timestamptz,
    created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX email_verification_tokens_user_id_idx ON email_verification_tokens (user_id);

-- 1-E 이전 계정은 설치와 관리자 생성만 만들었다(관리자가 보증한 주소). 인증 시각이 비어 있는 행을 모두 채운다(비활성 포함).
-- 이것이 없으면 인증 켬(기본)에서 그 계정이 로그인 403 으로 잠긴다. 이미 값이 있는 행은 건드리지 않는다
UPDATE users SET email_verified_at = now() WHERE email_verified_at IS NULL;
