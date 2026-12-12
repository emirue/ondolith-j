package dev.ondolithj.auth;

import jakarta.servlet.http.HttpSession;
import java.util.UUID;

/** 로그인 성공 — 세션 저장·재인증 도장 뒤(3-B B-12). 코어는 듣는 쪽을 모른다. */
public record LoginSucceeded(UUID userId, HttpSession session) {
}
