package dev.ondolithj.auth;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * 한도(분당. `…PerHour` 는 시간당)(ondolith D15 4.3-2). 사내망처럼 IP 가 하나로 뭉치는 곳을 위해 바꿀 수 있다. 장바구니 둘은 3-B B-8 —
 * 새 세션 첫 담기·익명 담기 전체. 주문 둘은 3-C C-15 — 비회원 IP·회원 계정. 결제 둘은 3-D PD-22·PD-10 — 승인 주문별 분당, 연결 확인 관리자별
 * 시간당. 결제 대사는 3-E PE-17 — 관리자별 분당(목록 쪽·반영이 함께 센다). 비회원 주문 조회 둘은 3-F PF-24 — IP 분당, 주문번호 시간당.
 * 4-B 셋은 IP 키다 — 검색·글 목록·상품 목록 분당(PB-3), 글 작성 분당(PB-4), 사진·첨부 올리기 시간당(PB-5).
 * 소셜은 로그인 시작·콜백이 함께 세는 IP 분당이다 — 익명 시작이 세션 행을 만든다(로그인 한 번이 둘을 센다).
 */
@ConfigurationProperties("ondolithj.rate-limit")
public record RateLimitProperties(@DefaultValue("10") int loginIp, @DefaultValue("5") int loginAccount,
		@DefaultValue("60") int adminIp, @DefaultValue("5") int reauth, @DefaultValue("5") int mailTestPerHour,
		@DefaultValue("3") int resetIpPerHour, @DefaultValue("5") int signupIpPerHour,
		@DefaultValue("3") int verifyResendPerHour, @DefaultValue("60") int uploadPerHour,
		@DefaultValue("10") int cartGuestIp, @DefaultValue("60") int cartAnonIp, @DefaultValue("10") int orderGuestIp,
		@DefaultValue("10") int orderMember, @DefaultValue("5") int paymentOrder, @DefaultValue("5") int paymentVerifyPerHour,
		@DefaultValue("10") int paymentReconcile, @DefaultValue("5") int guestLookupIp,
		@DefaultValue("3") int guestLookupOrderPerHour, @DefaultValue("120") int publicReadIp, @DefaultValue("10") int postIp,
		@DefaultValue("300") int uploadIpPerHour, @DefaultValue("20") int socialIp) {
}
