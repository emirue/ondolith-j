-- 소셜 로그인 연결(docs/superpowers/specs/2026-12-17-social-login.md). 계정을 만들지 않는다 — 로그인한 사람이 연결한 것만 있다.
-- 프로바이더 셋은 코드 상수다(SocialProvider). provider_uid 는 구글 sub(255자 이하 ASCII)·카카오 회원번호·네이버 response/id 다
CREATE TABLE social_accounts (
    -- 사용자를 지우면 연결도 지운다(3-J 사용자 삭제). 회수(A-402)·탈퇴는 처리기가 같은 트랜잭션에서 지운다
    user_id      uuid        NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    provider     text        NOT NULL CHECK (provider IN ('google', 'kakao', 'naver')),
    provider_uid text        NOT NULL CHECK (length(provider_uid) BETWEEN 1 AND 255),
    created_at   timestamptz NOT NULL DEFAULT now(),
    -- 소셜 계정 하나는 한 사용자에게만(원문 D74 「무엇이 막고 있나」)
    CONSTRAINT social_accounts_uid_uniq UNIQUE (provider, provider_uid),
    CONSTRAINT social_accounts_user_provider_uniq UNIQUE (user_id, provider)
);
