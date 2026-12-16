package dev.ondolithj.auth;

import java.util.Arrays;
import java.util.Optional;

/**
 * 권한 목록. 코드가 정하고 마이그레이션이 심는다(ondolith D15 P1) — 관리 UI 로 늘리지 않는다.
 * 권한 검사에 쓰는 authority 문자열은 enum 이름(ADMIN_ACCESS)이고, DB·API 의 키는 key()(admin.access)다.
 */
public enum Permission {

	ADMIN_ACCESS("admin.access", false, false),

	/** 시스템 정보 조회(A-602). */
	SETTINGS_VIEW("settings.view", false, false),

	/** 사이트 설정 변경(A-201). */
	SETTINGS_UPDATE("settings.update", false, false),

	/** 작업 로그 열람(A-601). */
	LOG_VIEW("log.view", false, false),

	/** 사용자 목록(A-401). */
	USER_VIEW("user.view", false, false),

	/** 사용자 생성(A-402). */
	USER_CREATE("user.create", false, false),

	/** 사용자 상세·비활성·활성(A-402). */
	USER_UPDATE("user.update", false, false),

	/** 타인 비밀번호 재설정 강제(A-402). */
	USER_RESET_PASSWORD("user.reset_password", false, false),

	/** 사용자 삭제(A-402). 되돌릴 수 없다 — 어느 내장 역할에도 주지 않는다(3-J PJ-3). */
	USER_DELETE("user.delete", false, false),

	/** 역할과 권한 구성 보기(A-403). */
	ROLE_VIEW("role.view", false, false),

	/** 사용자 역할 부여·빼기(A-405). */
	ROLE_ASSIGN("role.assign", false, false),

	/** 역할 권한 부여·빼기(A-404). */
	ROLE_MANAGE("role.manage", false, false),

	/** 페이지 목록(A-301). */
	PAGE_VIEW("page.view", false, false),

	/** 페이지 작성(A-302). */
	PAGE_CREATE("page.create", false, false),

	/** 페이지 상세·수정(A-302). */
	PAGE_UPDATE("page.update", false, false),

	/** 페이지 삭제(A-302). */
	PAGE_DELETE("page.delete", false, false),

	/** 페이지 발행·발행 취소(A-303). 발행된 페이지의 수정에도 요구한다(1-C1 스펙 17절 1). */
	PAGE_PUBLISH("page.publish", false, false),

	/** 메뉴 추가·수정·삭제(A-204). */
	MENU_MANAGE("menu.manage", false, false),

	/** 테마 목록 조회(A-202). */
	THEME_VIEW("theme.view", false, false),

	/** 활성 테마 교체(A-202). */
	THEME_ACTIVATE("theme.activate", false, false),

	/** 테마 올리기·지우기(A-203). 어떤 내장 역할에도 없다 — admin(superuser)만 갖는다. */
	THEME_UPLOAD("theme.upload", false, false),

	/**
	 * 테마가 선언한 화면의 값 읽기·저장(A-212, 6-J1). 전역 부여이거나 화면 하나로 좁힌 부여(role_permissions.theme_screen)다 — 게시판 범위
	 * (scoped)와 다른 칸이다. 전역 permissions 에는 전역 부여만 든다(ActorQuery). operator 전역.
	 */
	THEME_EDIT_CONTENT("theme.edit_content", false, false),

	/** 게시판 정의 조회(A-304). */
	BOARD_VIEW("board.view", false, false),

	/** 게시판 생성·수정·삭제(A-305). */
	BOARD_MANAGE("board.manage", false, false),

	/** 글 목록·본문 열람(P-203·P-204). 게시판 읽기 술어가 묻는 키다. */
	POST_READ("post.read", true, true),

	/** 글 작성(P-205). */
	POST_WRITE("post.write", true, true),

	/** 남의 글 수정·삭제·이동·고정(A-307·A-309). */
	POST_MODERATE("post.moderate", false, true),

	/** 비밀글 열람(P-204). 어떤 프리셋에도 없다(원문 D15 2.4). */
	POST_READ_SECRET("post.read_secret", false, true),

	/** 댓글·대댓글 작성(P-208). */
	COMMENT_WRITE("comment.write", true, true),

	/** 남의 댓글 수정·삭제(A-308). */
	COMMENT_MODERATE("comment.moderate", false, true),

	/** 상품·옵션·재고·카테고리 관리(A-509, 3-A1 스펙 A1-13). 쇼핑몰 전용. */
	PRODUCT_MANAGE("product.manage", false, false, true),

	/** 상품 목록·상세·관리 썸네일(A-501·A-502, 3-A2 스펙 A2-10). 쇼핑몰 전용. */
	PRODUCT_VIEW("product.view", false, false, true),

	/** 결제 목록·웹훅 이력(A-508·A-603, 3-E 스펙 PE-17·22). 쇼핑몰 전용. */
	PAYMENT_VIEW("payment.view", false, false, true),

	/** 주문 상태 바꾸기 — A-506·A-510, 결제 목록의 반영(3-E PE-19). 쇼핑몰 전용. */
	ORDER_UPDATE("order.update", false, false, true),

	/** 주문 목록·상세(A-504·A-505, 3-F 스펙 PF-23). 편집자에게 주지 않는다. 쇼핑몰 전용 — cms + 주문 있음에서는 A-504·A-505 가 쓴다. */
	ORDER_VIEW("order.view", false, false, true),

	/** 배송 전 주문 전체 취소와 취소 경로(배송 전·취소된 주문)의 환불(A-507, 3-G 스펙 PG-14·27). 쇼핑몰 전용. */
	ORDER_CANCEL("order.cancel", false, false, true),

	/** 환불 접수·실행·다시 확인·거부·사람 확인(A-507, 3-G 스펙 PG-12·13·27). 쇼핑몰 전용. */
	ORDER_REFUND("order.refund", false, false, true),

	/** 반품 수거 확인·거부·정산(A-511, 3-H 스펙 PH-16). 정산은 order.refund 도 요구한다. 쇼핑몰 전용. */
	ORDER_RETURN("order.return", false, false, true);

	private final String key;

	private final boolean visitor;

	private final boolean scoped;

	private final boolean shop;

	Permission(String key, boolean visitor, boolean scoped) {
		this(key, visitor, scoped, false);
	}

	Permission(String key, boolean visitor, boolean scoped, boolean shop) {
		this.key = key;
		this.visitor = visitor;
		this.scoped = scoped;
		this.shop = shop;
	}

	/**
	 * 방문자 권한(ondolith D15 R9: post.read·post.write·comment.write). 모두가 갖는 역할(anonymous·member)은 이것만 받는다 —
	 * 거기 관리 권한이 들어가면 가입한 누구나 그 권한을 갖는다. 끄면 R9 가 프리셋의 anonymous·member 부여를 버려 공개 게시판이 모두 404 다.
	 */
	public boolean visitor() {
		return visitor;
	}

	/** 게시판 범위로 줄 수 있는 권한(원문 D15 2.2 「스코프」 여섯). 범위 부여·읽기 술어(BoardAccess.canOn)·@BoardScope 는 이것만 받는다. */
	public boolean scoped() {
		return scoped;
	}

	/** 쇼핑몰 전용 권한(3-A1 스펙 A1-5). cms 에서는 쓰는 API 가 없어 기동 점검이 WARN 대신 INFO 한 줄로 접는다. */
	public boolean shop() {
		return shop;
	}

	public String key() {
		return key;
	}

	public static Optional<Permission> ofKey(String key) {
		return Arrays.stream(values()).filter(p -> p.key.equals(key)).findFirst();
	}
}
