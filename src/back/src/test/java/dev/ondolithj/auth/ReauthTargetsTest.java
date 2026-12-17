package dev.ondolithj.auth;

import static dev.ondolithj.auth.AuthFixture.PASSWORD;
import static org.assertj.core.api.Assertions.assertThat;

import dev.ondolithj.TestHttp;
import dev.ondolithj.account.PasswordReset;
import dev.ondolithj.commerce.catalog.ProductsApiTest;
import dev.ondolithj.commerce.payment.PaymentGateway;
import dev.ondolithj.commerce.payment.RefundFixture;
import fixture.payment.FakeGateway;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import tools.jackson.databind.json.JsonMapper;

/**
 * 처리기 대조(1-B2 스펙 3.4, D15 5.3-1). /api/admin 의 GET 이 아닌 처리기는 모두 두 표 중 하나에 있어야 한다 —
 * 새 상태 변경 API 는 재인증 대상인지 분류를 강제받는다.
 */
class ReauthTargetsTest {

	/** 재인증 대상(D15 5.3-1 의 1-B2 행). */
	static final Set<String> TARGETS = Set.of("POST /api/admin/users/{id}/deactivate", "POST /api/admin/users/{id}/activate",
			"POST /api/admin/roles/{id}/permissions", "POST /api/admin/roles/{id}/permissions/revoke",
			"POST /api/admin/users/{id}/roles", "POST /api/admin/users/{id}/roles/revoke", "POST /api/admin/themes",
			"POST /api/admin/mail", "POST /api/admin/users/{id}/reset-password", "POST /api/admin/boards/{id}/delete",
			"POST /api/admin/site-type", "POST /api/admin/shop/payment",
			// 3-G: 돈이 나가는 전체 취소·환불 접수(스펙 PG-10·12, 원문 15 5.3-1)
			"POST /api/admin/shop/orders/{orderNo}/cancel", "POST /api/admin/shop/orders/{orderNo}/refunds",
			// 3-G: 환불 실행·다시 확인(스펙 PG-13 — PG 취소를 부른다)
			"POST /api/admin/shop/orders/{orderNo}/refunds/{refundId}/execute",
			"POST /api/admin/shop/orders/{orderNo}/refunds/{refundId}/recheck",
			// 3-G: 사람이 닫는 환불(스펙 PG-31 — 돈이 나갔다고 적는다)
			"POST /api/admin/shop/orders/{orderNo}/refunds/{refundId}/resolve",
			// 3-H: 반품 정산은 환불 확정이다(스펙 PH-8, 개요 3.1 재인증 행 A-511)
			"POST /api/admin/shop/orders/{orderNo}/returns/{returnId}/settle",
			// 3-H2: 음수 차액 교환 완료는 환불 확정이다(스펙 PX-9 — Δ < 0 이면 order.refund + 재인증)
			"POST /api/admin/shop/orders/{orderNo}/exchanges/{returnId}/complete",
			// 3-H2b: 차액 직접 받음은 돈을 받았다고 적는다(스펙 PX-19 — order.refund + 재인증)
			"POST /api/admin/shop/orders/{orderNo}/exchanges/{returnId}/paid-directly",
			// 3-H2 보완: 차액 면제는 받을 돈을 포기한다(직접 받음과 같은 문)
			"POST /api/admin/shop/orders/{orderNo}/exchanges/{returnId}/waive-difference",
			// 3-J: 되돌릴 수 없는 사용자 삭제(스펙 PJ-2)
			"POST /api/admin/users/{id}/delete",
			// 6-D: 백업 만들기·내려받기 허락은 DB 전체와 업로드를 내보낸다(원문 A-604 — superuser + 재인증)
			"POST /api/admin/backups", "POST /api/admin/backups/{id}/download",
			// 6-E: 자동 백업 설정은 지시대로 재인증 대상이다 — 원문 FR-726·A-604·D15:537 은 묻지 않는다(decisions.md 「Phase 6-E 구현 결과」 사용자 확인)
			"POST /api/admin/backups/auto",
			// 6-F2: A-210 저장·연결 확인은 superuser + 재인증이다(원문 A-210 「동작별 권한」)
			"POST /api/admin/storage", "POST /api/admin/storage/verify",
			// 6-F3: 옮기기도 같은 문이다(원문 A-210 「동작별 권한」 — 이미 있는 파일까지 버킷으로 보낸다)
			"POST /api/admin/storage/migrate",
			// 소셜 로그인 A-206 저장은 superuser + 재인증이다(소셜 로그인 스펙 「주소」 표)
			"POST /api/admin/social",
			// 6-G: A-201 의 Turnstile 키 저장은 지시대로 superuser + 재인증이다 — 원문 A-201 은 settings.update 로 충분하다고 본다(사용자 확인)
			"POST /api/admin/turnstile");

	/**
	 * 페이지 저장·발행과 메뉴 저장·삭제는 일상 편집이고, 테마 켜기는 되돌릴 수 있고 테마 삭제는 다시 올릴 수 있다. 테마 올리기는 대상이다
	 * (1-C1 스펙 5절, 1-C4 스펙 5.4, 1-D 스펙 5.2, D15:544·545).
	 */
	static final Set<String> NOT_TARGETS = Set.of("POST /api/admin/settings", "POST /api/admin/reauth",
			"POST /api/admin/users", "POST /api/admin/pages", "POST /api/admin/pages/{id}/publish",
			"POST /api/admin/pages/{id}/unpublish", "POST /api/admin/pages/{id}", "POST /api/admin/pages/{id}/delete",
			"POST /api/admin/pages/media", "POST /api/admin/menus", "POST /api/admin/menus/{id}", "POST /api/admin/menus/{id}/delete",
			"POST /api/admin/themes/active", "POST /api/admin/themes/{key}/delete",
			// 6-J1: 테마 화면 값 저장은 일상 편집이다 — 원문 D15 5.3-1 재인증 표에 A-212 가 없다
			"POST /api/admin/theme-screens/{key}",
			"POST /api/admin/users/{id}/display-name", "POST /api/admin/mail/test", "POST /api/admin/boards",
			"POST /api/admin/boards/{id}", "POST /api/admin/boards/{id}/fields", "POST /api/admin/boards/{id}/fields/{fieldId}",
			"POST /api/admin/boards/{id}/fields/{fieldId}/delete", "POST /api/admin/comments/delete",
			"POST /api/admin/comments/{id}", "POST /api/admin/attachments/{id}/delete", "POST /api/admin/posts/action",
			"POST /api/admin/user-fields", "POST /api/admin/user-fields/{id}", "POST /api/admin/user-fields/{id}/delete",
			"POST /api/admin/shop/categories", "POST /api/admin/shop/categories/{id}", "POST /api/admin/shop/categories/{id}/delete",
			"POST /api/admin/shop/products", "POST /api/admin/shop/products/{id}", "POST /api/admin/shop/products/{id}/delete",
			"POST /api/admin/shop/products/{id}/options", "POST /api/admin/shop/products/{id}/variants",
			"POST /api/admin/shop/products/{id}/images", "POST /api/admin/shop/images/{id}/delete", "POST /api/admin/shop/terms",
			"POST /api/admin/shop/policy", "POST /api/admin/shop/payment/verify",
			// 3-E R-11: PG 결과로 반영은 결과를 PG 가 정한다(관리자가 고르지 못한다)
			"POST /api/admin/shop/payments/{paymentId}/resolve",
			// 3-F: 주문 전이·송장은 원문 15 5.3-1 재인증 표에 없다(스펙 PF-9)
			"POST /api/admin/shop/orders/{orderNo}/transition", "POST /api/admin/shop/orders/{orderNo}/shipment",
			// 3-G: 환불 거부는 돈이 나가지 않는다(스펙 PG-13)
			"POST /api/admin/shop/orders/{orderNo}/refunds/{refundId}/reject",
			// 3-H: 수거 확인·반품 거부는 창고 담당의 일이고 돈이 나가지 않는다(스펙 PH-6·7)
			"POST /api/admin/shop/orders/{orderNo}/returns/{returnId}/collect",
			"POST /api/admin/shop/orders/{orderNo}/returns/{returnId}/reject",
			// 3-H2: 교환 수거 확인·거부도 돈이 나가지 않는다(스펙 PX-7·8·22)
			"POST /api/admin/shop/orders/{orderNo}/exchanges/{returnId}/collect",
			"POST /api/admin/shop/orders/{orderNo}/exchanges/{returnId}/reject",
			// 3-H2b: 차액 결제 다시 확인은 결과를 PG 가 정한다(3-E R-11 과 같다)
			"POST /api/admin/shop/orders/{orderNo}/exchanges/{returnId}/payment/recheck",
			// 3-I: 입고·조사는 A-503 조합 저장과 같은 재고 동작이고(스펙 PI-9) 피킹은 아무 행도 바꾸지 않는다(PI-8) — 돈이 오가지 않고 개요 재인증 행에 없다
			"POST /api/admin/shop/stock/receive", "POST /api/admin/shop/stock/count", "POST /api/admin/shop/orders/{orderNo}/pick",
			// 6-B: A-211 검색 노출은 공개 값뿐이고 원문 A-211 에 재인증이 없다(A-201 과 같다)
			"POST /api/admin/seo");

	/**
	 * role 은 editor, operator 는 A-405 로 줄 역할, page·doomed 는 @BeforeAll 이 만든 페이지(doomed 는 삭제만 쓴다).
	 * menu·doomedMenu 는 @BeforeAll 이 만든 메뉴(doomedMenu 는 삭제만 쓴다). board·doomedBoard 는 @BeforeAll 이 만든 게시판(doomedBoard 는
	 * 삭제만 쓴다). field·doomedField 는 @BeforeAll 이 board 에 만든 필드(doomedField 는 삭제만 쓴다). comment·doomedComment 는
	 * @BeforeAll 이 board 의 글에 만든 댓글(doomedComment 는 A-308 삭제만 쓴다). doomedAttachment 는 같은 글의 첨부 행(파일 없음 — A-309
	 * 삭제는 204 이고 deleteIfExists 라 WARN 도 없다). post 는 comment 의 글이다 — A-308 수정이 본문을 rt-c 그대로 다시 쓰고 A-308 삭제는
	 * doomedComment 만 지우므로 어느 차례로 돌아도 그대로다. userField·doomedUserField 는 @BeforeAll 이 만든 회원
	 * 항목(doomedUserField 는 삭제만 쓴다). category·doomedCategory 는 @BeforeAll 이 만든 카테고리(doomedCategory 는 삭제만 쓴다).
	 * product·doomedProduct 는 @BeforeAll 이 만든 상품(product 는 조합 {} 하나, doomedProduct 는 삭제만 쓴다). productVariant 는 product 의
	 * 조합 {} 이다. doomedImage 는 product 의 사진 행(파일 없음 — 삭제만 쓴다). 사진 올리기가 product 에 행을 더하므로 고정 stored_path 로 고른다.
	 */
	record Ids(UUID user, UUID role, UUID operator, UUID page, UUID doomed, UUID menu, UUID doomedMenu, UUID board,
			UUID doomedBoard, UUID field, UUID doomedField, UUID comment, UUID doomedComment, UUID doomedAttachment, UUID post,
			UUID userField, UUID doomedUserField, UUID category, UUID doomedCategory, UUID product, UUID doomedProduct,
			UUID productVariant, UUID doomedImage) {
	}

	record Call(String path, String body) {
	}

	static final AtomicInteger SEQ = new AtomicInteger();

	static final String DOOMED_IMAGE = "products/2026/12/00000000-0000-4000-8000-0000000000d0";

	static final JsonMapper JSON = JsonMapper.builder().build();

	static AuthFixture f;

	@BeforeAll
	static void start() throws Exception {
		// 카테고리 경로가 열거되게 shop 으로 띄운다(3-A1 스펙 6절) — cms 면 분류가 조용히 빠진다
		f = new AuthFixture().startShop(false);
		f.sql("INSERT INTO pages (slug, title, body_html) VALUES ('rt-page', '시험', '<p>a</p>'), "
				+ "('rt-doomed', '시험', '<p>a</p>')");
		f.sql("INSERT INTO menus (title, url) VALUES ('rt-menu', '/rt'), ('rt-doomed-menu', '/rt')");
		f.sql("INSERT INTO themes (key, definition) VALUES ('rt-doomed', '{\"format\": 1}'::jsonb)");
		f.sql("INSERT INTO boards (slug, name) VALUES ('rt-board', '시험'), ('rt-doomed-board', '시험')");
		f.sql("INSERT INTO board_fields (board_id, key, label, field_type) SELECT id, k, '시험', 'text' FROM boards, "
				+ "(VALUES ('rt_f'), ('rt_doomed_f')) v(k) WHERE slug = 'rt-board'");
		f.sql("INSERT INTO posts (board_id, title, body, body_html) SELECT id, '시험', 'a', '<p>a</p>' FROM boards WHERE slug = 'rt-board'");
		f.sql("INSERT INTO comments (post_id, body) SELECT p.id, v.b FROM posts p JOIN boards b ON b.id = p.board_id, "
				+ "(VALUES ('rt-c'), ('rt-doomed-c')) v(b) WHERE b.slug = 'rt-board'");
		f.sql("INSERT INTO attachments (post_id, stored_path, original_name, mime_type, byte_size) SELECT p.id, "
				+ "'attachments/2026/12/' || gen_random_uuid(), 'rt-doomed-a.txt', 'text/plain', 1 FROM posts p JOIN boards b ON b.id = p.board_id "
				+ "WHERE b.slug = 'rt-board'");
		// 회원 항목 키는 밑줄이다(하이픈은 키 꼴 위반)
		f.sql("INSERT INTO user_fields (key, label, field_type) VALUES ('rt_uf', '시험', 'text'), ('rt_doomed_uf', '시험', 'text')");
		f.sql("INSERT INTO categories (name, slug) VALUES ('시험', 'rt-cat'), ('시험', 'rt-doomed-cat')");
		f.sql("INSERT INTO products (slug, name, base_price) VALUES ('rt-prod', '시험', 0), ('rt-doomed-prod', '시험', 0)");
		f.sql("INSERT INTO product_variants (product_id, option_values) SELECT id, '{}' FROM products WHERE slug = 'rt-prod'");
		f.sql("INSERT INTO product_images (id, product_id, stored_path, mime_type, width, height, byte_size) SELECT gen_random_uuid(), id, "
				+ "?, 'image/png', 4, 3, 1 FROM products WHERE slug = 'rt-prod'", DOOMED_IMAGE);
		// 시험 발송은 닫힌 포트로 가 곧바로 refused 200 이다(1-E 스펙 13.3)
		int closed;
		try (ServerSocket s = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
			closed = s.getLocalPort();
		}
		f.mail(closed);
		// 연결 확인(대상 아님)이 409 가 아니라 200 이 되게 결제 설정을 넣는다 — 가짜 PG 공장이 조회를 받는다(3-D 스펙 PD-26)
		FakeGateway.configure(f);
	}

	@AfterAll
	static void stop() {
		f.close();
	}

	/** `<메서드> <패턴>`. 메서드 제한이 없는 매핑은 `ANY <패턴>`. */
	static Set<String> keys(ConfigurableApplicationContext ctx) {
		Map<RequestMappingInfo, HandlerMethod> mappings = new HashMap<>();
		ctx.getBeansOfType(RequestMappingHandlerMapping.class).values().forEach(m -> mappings.putAll(m.getHandlerMethods()));
		Set<String> keys = new TreeSet<>();
		mappings.keySet().forEach(info -> {
			Set<String> methods = info.getMethodsCondition().getMethods().stream().map(RequestMethod::name)
				.collect(Collectors.toSet());
			info.getPatternValues().stream().filter(p -> p.startsWith("/api/admin")).forEach(p -> {
				if (methods.isEmpty()) {
					keys.add("ANY " + p);
				}
				methods.stream().filter(m -> !m.equals("GET")).forEach(m -> keys.add(m + " " + p));
			});
		});
		return keys;
	}

	static Set<String> unclassified(ConfigurableApplicationContext ctx) {
		Set<String> keys = keys(ctx);
		keys.removeAll(TARGETS);
		keys.removeAll(NOT_TARGETS);
		return keys;
	}

	/** 키마다 실제로 보낼 요청. 발행은 보내기 직전 상세의 updated_at 을 싣는다 — 다른 키의 수정이 먼저 돌면 값이 바뀐다. */
	static Call call(String key, Ids ids, TestHttp http) throws Exception {
		return switch (key) {
			case "POST /api/admin/settings" -> new Call("/api/admin/settings", "{\"name\": \"이름-" + SEQ.incrementAndGet() + "\"}");
			case "POST /api/admin/seo" -> new Call("/api/admin/seo", "{\"noindex\": false}");
			// 재인증 줄이 빠지면 만들기는 작업 로그가 생겨 state 가 바뀌고, 내려받기 허락은 없는 묶음이라 404 다(재인증 403 단언이 잡는다)
			case "POST /api/admin/backups" -> new Call("/api/admin/backups", "");
			case "POST /api/admin/backups/{id}/download" -> new Call("/api/admin/backups/20261216-000000-000/download", "");
			// 고른 적 없는 설정(꺼짐·0시·7개)과 다른 값 — 재인증 줄이 빠지면 설정 행이 생겨 state 가 바뀐다
			case "POST /api/admin/backups/auto" -> new Call("/api/admin/backups/auto", "{\"enabled\": true, \"hour\": 5, \"keep\": 3}");
			case "POST /api/admin/reauth" -> new Call("/api/admin/reauth", "{\"password\": \"" + PASSWORD + "\"}");
			case "POST /api/admin/users" -> new Call("/api/admin/users", "{\"email\": \"created" + SEQ.incrementAndGet()
					+ "@ondolith.test\", \"display_name\": \"새 사용자\"}");
			case "POST /api/admin/users/{id}/deactivate" -> new Call("/api/admin/users/" + ids.user() + "/deactivate", "");
			case "POST /api/admin/users/{id}/activate" -> new Call("/api/admin/users/" + ids.user() + "/activate", "");
			// ids() 가 매번 새 사용자를 만들어 지워도 다른 키에 닿지 않는다
			case "POST /api/admin/users/{id}/delete" -> new Call("/api/admin/users/" + ids.user() + "/delete", "");
			// 강제 재설정은 대상이다(1-E 스펙 3.7·6.4)
			case "POST /api/admin/users/{id}/reset-password" -> new Call("/api/admin/users/" + ids.user() + "/reset-password", "");
			case "POST /api/admin/roles/{id}/permissions" -> new Call("/api/admin/roles/" + ids.role() + "/permissions",
					"{\"permission\": \"log.view\"}");
			case "POST /api/admin/roles/{id}/permissions/revoke" -> new Call(
					"/api/admin/roles/" + ids.role() + "/permissions/revoke", "{\"permission\": \"log.view\"}");
			case "POST /api/admin/users/{id}/roles" -> new Call("/api/admin/users/" + ids.user() + "/roles",
					"{\"role_id\": \"" + ids.operator() + "\"}");
			case "POST /api/admin/users/{id}/roles/revoke" -> new Call("/api/admin/users/" + ids.user() + "/roles/revoke",
					"{\"role_id\": \"" + ids.operator() + "\"}");
			case "POST /api/admin/pages" -> new Call("/api/admin/pages", "{\"slug\": \"rt-" + SEQ.incrementAndGet()
					+ "\", \"title\": \"시험\", \"body_html\": \"<p>a</p>\"}");
			case "POST /api/admin/pages/{id}/publish" -> new Call("/api/admin/pages/" + ids.page() + "/publish",
					"{\"updated_at\": \"" + JSON.readTree(http.get("/api/admin/pages/" + ids.page()).body()).get("updated_at")
						.asString() + "\"}");
			case "POST /api/admin/pages/{id}/unpublish" -> new Call("/api/admin/pages/" + ids.page() + "/unpublish", "");
			// 같은 값으로 고친다 — 다른 키의 call 과 도는 순서에 상관없이 204
			case "POST /api/admin/pages/{id}" -> new Call("/api/admin/pages/" + ids.page(),
					"{\"slug\": \"rt-page\", \"title\": \"시험\", \"body_html\": \"<p>a</p>\"}");
			case "POST /api/admin/pages/{id}/delete" -> new Call("/api/admin/pages/" + ids.doomed() + "/delete", "");
			case "POST /api/admin/menus" -> new Call("/api/admin/menus", "{\"title\": \"시험\", \"url\": \"/rt\"}");
			// 페이지 수정과 같이 같은 값으로 고친다
			case "POST /api/admin/menus/{id}" -> new Call("/api/admin/menus/" + ids.menu(),
					"{\"title\": \"rt-menu\", \"url\": \"/rt\"}");
			case "POST /api/admin/menus/{id}/delete" -> new Call("/api/admin/menus/" + ids.doomedMenu() + "/delete", "");
			// 내장 default 는 언제나 켤 수 있다
			case "POST /api/admin/themes/active" -> new Call("/api/admin/themes/active", "{\"key\": \"default\"}");
			// 올리기는 대상이라 창이 닫히면 아무것도 쓰지 않는다. 삭제는 @BeforeAll 이 만든 행 하나(다시 올릴 수 있어 대상 아님)
			case "POST /api/admin/themes" -> new Call("/api/admin/themes",
					"{\"format\": 1, \"key\": \"rt-up\", \"name\": \"시험\", \"base\": \"light\"}");
			case "POST /api/admin/themes/{key}/delete" -> new Call("/api/admin/themes/rt-doomed/delete", "");
			// 6-J1: 활성 테마가 화면을 선언해야 204 다. 테마 켜기의 call 이 활성을 default 로 바꾸므로 부를 때마다 다시 켠다
			case "POST /api/admin/theme-screens/{key}" -> {
				f.sql("INSERT INTO themes (key, definition) VALUES ('rt-screens', ?::jsonb) ON CONFLICT (key) DO NOTHING",
						"{\"format\": 1, \"key\": \"rt-screens\", \"name\": \"시험\", \"base\": \"light\", \"screens\": [{\"key\": \"hero\", "
								+ "\"title\": \"시험\", \"fields\": [{\"key\": \"headline\", \"label\": \"제목\", \"type\": \"text\"}]}]}");
				f.sql("INSERT INTO settings (key, value) VALUES ('theme.active', 'rt-screens') "
						+ "ON CONFLICT (key) DO UPDATE SET value = EXCLUDED.value");
				yield new Call("/api/admin/theme-screens/hero", "{\"theme_key\": \"rt-screens\", \"values\": {\"headline\": \"시험\"}}");
			}
			// 표시 이름 수정은 대상 아님(1-E4 스펙 3.7)
			case "POST /api/admin/users/{id}/display-name" -> new Call("/api/admin/users/" + ids.user() + "/display-name",
					"{\"display_name\": \"시험 이름\"}");
			// A-205 저장은 대상이다(1-E 스펙 3.7, R7)
			case "POST /api/admin/mail" -> new Call("/api/admin/mail",
					"{\"host\":\"127.0.0.1\",\"port\":2525,\"tls\":\"none\",\"username\":\"\",\"password\":\"\",\"from\":\"rt@ondolith.test\",\"from_name\":\"\"}");
			// 유형 전환은 대상이다(3-A1 스펙 A1-8, R-4). fixture 는 shop 이라 다른 유형을 보낸다 — 재인증 줄이 빠지면 상태가 바뀐다
			case "POST /api/admin/site-type" -> new Call("/api/admin/site-type", "{\"type\": \"cms\"}");
			// A-210: 로컬 저장은 늘 작업 로그를 남기고, 연결 확인은 닫힌 포트로 가 「닿지 못함」을 남긴다 — 재인증 줄이 빠지면 로그가 는다
			case "POST /api/admin/storage" -> new Call("/api/admin/storage", "{\"backend\": \"local\"}");
			// 저장 위치가 로컬이라 재인증 줄이 빠지면 422 다(재인증 403 단언이 잡는다)
			case "POST /api/admin/storage/migrate" -> new Call("/api/admin/storage/migrate", "");
			case "POST /api/admin/storage/verify" -> new Call("/api/admin/storage/verify", "{\"backend\": \"s3\", \"endpoint\": "
					+ "\"http://127.0.0.1:1\", \"region\": \"ap-northeast-2\", \"bucket\": \"rt-bucket\", \"access_key\": "
					+ "\"fake-access-key-rt\", \"secret_key\": \"fake-secret-rt\"}");
			// 시험 발송은 대상 아님(1-E 스펙 5.3)
			case "POST /api/admin/mail/test" -> new Call("/api/admin/mail/test", "{\"subject\": \"\", \"body\": \"\"}");
			// 게시판 만들기는 대상 아님(Phase 2 스펙 1.9). 슬러그는 매번 새로
			case "POST /api/admin/boards" -> new Call("/api/admin/boards", "{\"name\":\"시험\",\"slug\":\"rt-b"
					+ SEQ.incrementAndGet() + "\",\"skin\":\"default\",\"per_page\":20,\"preset\":\"private\"}");
			// 게시판 수정은 대상 아님, 같은 값으로 고친다. 삭제는 대상이다(Phase 2 스펙 1.9, 원문 15 5.3-1)
			case "POST /api/admin/boards/{id}" -> new Call("/api/admin/boards/" + ids.board(),
					"{\"name\":\"시험\",\"slug\":\"rt-board\",\"skin\":\"default\",\"per_page\":20}");
			case "POST /api/admin/boards/{id}/delete" -> new Call("/api/admin/boards/" + ids.doomedBoard() + "/delete", "");
			// 필드 정의 셋은 대상 아님(Phase 2 스펙 1.9). 만들기는 키를 매번 새로, 수정은 같은 값으로, 삭제는 doomedField
			case "POST /api/admin/boards/{id}/fields" -> new Call("/api/admin/boards/" + ids.board() + "/fields", "{\"key\":\"rt_f"
					+ SEQ.incrementAndGet() + "\",\"label\":\"시험\",\"type\":\"text\",\"required\":false,\"show_in_list\":false,\"options\":[],\"sort_order\":0}");
			case "POST /api/admin/boards/{id}/fields/{fieldId}" -> new Call("/api/admin/boards/" + ids.board() + "/fields/" + ids.field(),
					"{\"key\":\"rt_f\",\"label\":\"시험\",\"type\":\"text\",\"required\":false,\"show_in_list\":false,\"options\":[],\"sort_order\":0}");
			case "POST /api/admin/boards/{id}/fields/{fieldId}/delete" -> new Call(
					"/api/admin/boards/" + ids.board() + "/fields/" + ids.doomedField() + "/delete", "");
			// A-308 삭제·수정은 대상 아님(Phase 2 스펙 1.9). 삭제는 doomedComment, 수정은 같은 본문으로
			case "POST /api/admin/comments/delete" -> new Call("/api/admin/comments/delete",
					"{\"ids\": [\"" + ids.doomedComment() + "\"]}");
			case "POST /api/admin/comments/{id}" -> new Call("/api/admin/comments/" + ids.comment(), "{\"body\": \"rt-c\"}");
			// A-309 삭제는 대상 아님(2-E2 스펙 1.9)
			case "POST /api/admin/attachments/{id}/delete" -> new Call("/api/admin/attachments/" + ids.doomedAttachment() + "/delete", "");
			// A-307 동작은 대상 아님(2-F 계획 해석 16). 고정은 다시 보내도 204 다
			case "POST /api/admin/posts/action" -> new Call("/api/admin/posts/action",
					"{\"ids\": [\"" + ids.post() + "\"], \"action\": \"pin\"}");
			// 회원 항목 정의 셋은 대상 아님(Phase 2 스펙 1.9). 키가 전역 유일이라 만들기는 매번 새로, 수정은 같은 값으로, 삭제는 doomedUserField
			case "POST /api/admin/user-fields" -> new Call("/api/admin/user-fields", "{\"key\":\"rt_uf" + SEQ.incrementAndGet()
					+ "\",\"label\":\"시험\",\"type\":\"text\",\"required\":false,\"options\":[],\"sort_order\":0}");
			case "POST /api/admin/user-fields/{id}" -> new Call("/api/admin/user-fields/" + ids.userField(),
					"{\"key\":\"rt_uf\",\"label\":\"시험\",\"type\":\"text\",\"required\":false,\"options\":[],\"sort_order\":0}");
			case "POST /api/admin/user-fields/{id}/delete" -> new Call("/api/admin/user-fields/" + ids.doomedUserField() + "/delete", "");
			// A-509 셋은 대상 아님(3-A1 스펙 6절 — 원문 15 5.3-1 표에 없다). 슬러그는 매번 새로, 수정은 같은 값으로, 삭제는 doomedCategory
			case "POST /api/admin/shop/categories" -> new Call("/api/admin/shop/categories", "{\"name\":\"시험\",\"slug\":\"rt-cat-"
					+ SEQ.incrementAndGet() + "\"}");
			case "POST /api/admin/shop/categories/{id}" -> new Call("/api/admin/shop/categories/" + ids.category(),
					"{\"name\":\"시험\"}");
			case "POST /api/admin/shop/categories/{id}/delete" -> new Call(
					"/api/admin/shop/categories/" + ids.doomedCategory() + "/delete", "");
			// 상품 쓰기는 대상 아님(3-A2 스펙 6절 — 원문 15 5.3-1 「일상 편집」). 만들기는 슬러그를 매번 새로, 고치기는 같은 값으로, 삭제는 doomedProduct
			case "POST /api/admin/shop/products" -> new Call("/api/admin/shop/products", "{\"name\":\"시험\",\"slug\":\"rt-prod-"
					+ SEQ.incrementAndGet() + "\",\"base_price\":0,\"category_ids\":[]}");
			case "POST /api/admin/shop/products/{id}" -> new Call("/api/admin/shop/products/" + ids.product(),
					"{\"name\":\"시험\",\"slug\":\"rt-prod\",\"base_price\":0,\"is_visible\":false,\"category_ids\":[]}");
			case "POST /api/admin/shop/products/{id}/delete" -> new Call(
					"/api/admin/shop/products/" + ids.doomedProduct() + "/delete", "");
			// 옵션은 그룹 없는 상품에 빈 목록(204), 조합은 {} 를 같은 값으로
			case "POST /api/admin/shop/products/{id}/options" -> new Call("/api/admin/shop/products/" + ids.product() + "/options",
					"{\"options\":[]}");
			case "POST /api/admin/shop/products/{id}/variants" -> new Call("/api/admin/shop/products/" + ids.product() + "/variants",
					"{\"variants\":[{\"id\":\"" + ids.productVariant() + "\",\"price_delta\":0,\"hidden\":false}]}");
			// 사진 지우기는 행만 있는 doomedImage(파일이 없어도 행이 지워지면 204)
			case "POST /api/admin/shop/images/{id}/delete" -> new Call("/api/admin/shop/images/" + ids.doomedImage() + "/delete", "");
			// 약관 추가·정책 저장은 대상 아님(3-C 스펙 C-23·R-13 — 원문 15 5.3-1 「약관·정책 등 일상 편집」). 약관은 종류를 매번 새로
			case "POST /api/admin/shop/terms" -> new Call("/api/admin/shop/terms", "{\"kind\":\"rt-terms-" + SEQ.incrementAndGet()
					+ "\",\"version\":\"v1\",\"body\":\"시험\",\"is_required\":false}");
			case "POST /api/admin/shop/policy" -> new Call("/api/admin/shop/policy",
					"{\"shipping_flat_fee\":0,\"shipping_free_threshold\":0}");
			// A-209 저장은 대상이다(3-D 스펙 PD-8 — 최고 관리자 + 재인증). 키는 누가 봐도 가짜다. 시크릿 봉인 값이 늘 바뀌어 재인증 줄이 빠지면 설정이 바뀐다
			case "POST /api/admin/shop/payment" -> new Call("/api/admin/shop/payment", "{\"provider\":\"toss\",\"client_key\":\""
					+ FakeGateway.CLIENT_KEY + "\",\"secret_key\":\"" + FakeGateway.SECRET_KEY + "\"}");
			// A-206 저장. 시크릿 봉인 값이 늘 바뀌어 재인증 줄이 빠지면 설정이 바뀐다. 키는 누가 봐도 가짜다
			case "POST /api/admin/social" -> new Call("/api/admin/social",
					"{\"provider\":\"google\",\"client_id\":\"fake-client\",\"client_secret\":\"fake-secret\",\"enabled\":false}");
			// A-201 Turnstile 키 저장. 비밀 키 봉인 값이 늘 바뀌어 재인증 줄이 빠지면 설정이 바뀐다. 키는 누가 봐도 가짜다
			case "POST /api/admin/turnstile" -> new Call("/api/admin/turnstile", "{\"site_key\":\"0x-fake-site\",\"secret_key\":\"fake-secret\"}");
			// 연결 확인은 대상 아님(3-D 스펙 PD-10 — 저장된 설정으로 조회만, 본문 없음)
			case "POST /api/admin/shop/payment/verify" -> new Call("/api/admin/shop/payment/verify", "");
			// PG 결과로 반영은 대상 아님(3-E R-11 — 결과를 PG 가 정한다). 결과 불명 결제를 매번 새로 심고 그 키에만 조회가 DONE 을 답한다
			case "POST /api/admin/shop/payments/{paymentId}/resolve" -> new Call("/api/admin/shop/payments/" + unresolved() + "/resolve", "");
			// A-506·A-510 은 대상 아님(3-F 계획 해석 5). 주문은 매번 새로 — paid 를 배송 준비로, preparing 에 첫 송장
			case "POST /api/admin/shop/orders/{orderNo}/transition" -> new Call("/api/admin/shop/orders/" + order("paid") + "/transition",
					"{\"from\":\"paid\",\"to\":\"preparing\"}");
			case "POST /api/admin/shop/orders/{orderNo}/shipment" -> new Call("/api/admin/shop/orders/" + order("preparing") + "/shipment",
					"{\"from\":\"preparing\",\"carrier\":\"cj\",\"tracking_no\":\"1234\"}");
			// 전체 취소·환불 접수는 대상이다(3-G 스펙 PG-10·12). 승인 결제가 있는 paid 주문을 매번 새로 — 재인증 줄이 빠지면 작업 로그가 는다
			case "POST /api/admin/shop/orders/{orderNo}/cancel" -> new Call("/api/admin/shop/orders/" + paid()[0] + "/cancel",
					"{\"request_key\":\"" + UUID.randomUUID() + "\"}");
			case "POST /api/admin/shop/orders/{orderNo}/refunds" -> {
				String[] o = paid();
				yield new Call("/api/admin/shop/orders/" + o[0] + "/refunds", "{\"request_key\":\"" + UUID.randomUUID()
						+ "\",\"items\":[{\"order_item_id\":\"" + o[1] + "\",\"quantity\":1}]}");
			}
			// 실행은 requested, 다시 확인은 sent 환불 행 — 재인증 줄이 빠지면 결제 설정이 없어 503 이라 재인증 403 단언이 잡는다
			case "POST /api/admin/shop/orders/{orderNo}/refunds/{refundId}/execute" -> {
				String[] r = refundRow("requested");
				yield new Call("/api/admin/shop/orders/" + r[0] + "/refunds/" + r[1] + "/execute", "");
			}
			case "POST /api/admin/shop/orders/{orderNo}/refunds/{refundId}/recheck" -> {
				String[] r = refundRow("sent");
				yield new Call("/api/admin/shop/orders/" + r[0] + "/refunds/" + r[1] + "/recheck", "");
			}
			// 결제사 확인 — 재인증 줄이 빠지면 조회 결과가 200(lookup_failed)이라 재인증 403 단언이 잡는다
			case "POST /api/admin/shop/orders/{orderNo}/refunds/{refundId}/resolve" -> {
				String[] r = refundRow("requested");
				yield new Call("/api/admin/shop/orders/" + r[0] + "/refunds/" + r[1] + "/resolve", "{\"reason\":\"시험\"}");
			}
			// 거부는 창이 닫혀도 204(살아 있는 주문의 requested)
			case "POST /api/admin/shop/orders/{orderNo}/refunds/{refundId}/reject" -> {
				String[] r = refundRow("requested");
				yield new Call("/api/admin/shop/orders/" + r[0] + "/refunds/" + r[1] + "/reject", "{\"reason\":\"시험\"}");
			}
			// 반품: 수거 확인·거부는 requested, 정산은 collected 반품 — 재인증 줄이 빠지면 환불 행과 작업 로그가 생겨 state 가 바뀐다
			case "POST /api/admin/shop/orders/{orderNo}/returns/{returnId}/collect" -> {
				String[] r = returnRow("requested");
				yield new Call("/api/admin/shop/orders/" + r[0] + "/returns/" + r[1] + "/collect", "{\"fault\":\"buyer\"}");
			}
			case "POST /api/admin/shop/orders/{orderNo}/returns/{returnId}/reject" -> {
				String[] r = returnRow("requested");
				yield new Call("/api/admin/shop/orders/" + r[0] + "/returns/" + r[1] + "/reject", "{\"reason\":\"시험\"}");
			}
			case "POST /api/admin/shop/orders/{orderNo}/returns/{returnId}/settle" -> {
				String[] r = returnRow("collected");
				yield new Call("/api/admin/shop/orders/" + r[0] + "/returns/" + r[1] + "/settle", "");
			}
			case "POST /api/admin/shop/orders/{orderNo}/exchanges/{returnId}/collect" -> {
				String[] r = exchangeRow("requested", 0);
				yield new Call("/api/admin/shop/orders/" + r[0] + "/exchanges/" + r[1] + "/collect", "");
			}
			case "POST /api/admin/shop/orders/{orderNo}/exchanges/{returnId}/reject" -> {
				String[] r = exchangeRow("requested", 0);
				yield new Call("/api/admin/shop/orders/" + r[0] + "/exchanges/" + r[1] + "/reject", "{\"reason\":\"시험\"}");
			}
			// 완료는 수거한 음수 차액 교환(몫 1000) — 재인증 줄이 빠지면 환불 행과 작업 로그가 생겨 state 가 바뀐다
			case "POST /api/admin/shop/orders/{orderNo}/exchanges/{returnId}/complete" -> {
				String[] r = exchangeRow("collected", -1000);
				yield new Call("/api/admin/shop/orders/" + r[0] + "/exchanges/" + r[1] + "/complete", "");
			}
			// 차액 결제 다시 확인은 대상 아님 — 결과 불명 차액 결제를 매번 새로 심고 그 키에만 조회가 DONE 을 답한다
			case "POST /api/admin/shop/orders/{orderNo}/exchanges/{returnId}/payment/recheck" -> {
				RefundFixture.DiffPending d = RefundFixture.diffPending(f, null, 2000);
				String diffKey = ProductsApiTest.one(f, "SELECT payment_key FROM payments WHERE id = ?",
						RefundFixture.diffPayment(f, d.returnId(), "pending", 2000));
				FakeGateway.onLookup = k -> k.equals(diffKey) ? FakeGateway.done(k, d.returnId().toString(), 2000, PaymentGateway.PgState.APPROVED)
						: new PaymentGateway.Outcome.NotFound();
				yield new Call("/api/admin/shop/orders/" + d.placed().orderNo() + "/exchanges/" + d.returnId() + "/payment/recheck", "");
			}
			// 차액 직접 받음은 대상 — 재인증 줄이 빠지면 주문이 교환발송으로 가고 작업 로그가 생겨 state 가 바뀐다
			case "POST /api/admin/shop/orders/{orderNo}/exchanges/{returnId}/paid-directly" -> {
				RefundFixture.DiffPending d = RefundFixture.diffPending(f, null, 2000);
				yield new Call("/api/admin/shop/orders/" + d.placed().orderNo() + "/exchanges/" + d.returnId() + "/paid-directly",
						"{\"reason\":\"시험\"}");
			}
			case "POST /api/admin/shop/orders/{orderNo}/exchanges/{returnId}/waive-difference" -> {
				RefundFixture.DiffPending d = RefundFixture.diffPending(f, null, 2000);
				yield new Call("/api/admin/shop/orders/" + d.placed().orderNo() + "/exchanges/" + d.returnId() + "/waive-difference",
						"{\"reason\":\"시험\"}");
			}
			// 입고·조사·피킹은 대상 아님(3-I). 입고는 rt-prod 조합에 1, 조사는 보내기 직전 재고를 장부·실측으로(조정 0)
			case "POST /api/admin/shop/stock/receive" -> new Call("/api/admin/shop/stock/receive",
					"{\"variant_id\":\"" + ids.productVariant() + "\",\"quantity\":1}");
			case "POST /api/admin/shop/stock/count" -> {
				String stock = ProductsApiTest.one(f, "SELECT stock::text FROM product_variants WHERE id = ?", ids.productVariant());
				yield new Call("/api/admin/shop/stock/count",
						"{\"variant_id\":\"" + ids.productVariant() + "\",\"counted\":" + stock + ",\"ledger\":" + stock + "}");
			}
			// 피킹은 paid() 주문(rt-prod 조합 1개)을 조합 id 로 한 번 — 다 세어 200 complete
			case "POST /api/admin/shop/orders/{orderNo}/pick" -> new Call("/api/admin/shop/orders/" + paid()[0] + "/pick",
					"{\"code\":\"" + ids.productVariant() + "\",\"counted\":{}}");
			default -> throw new IllegalStateException("표에 요청을 더한다: " + key);
		};
	}

	/**
	 * 재인증 대상이 바꿀 수 있는 것 전부와 작업 로그 건수. 발송 큐를 먼저 비운다 — 생성 메일은 닫힌 포트로 가 재시도 뒤 mail.failed 행을
	 * 비동기로 쓴다(1-E2 계획 해석 22).
	 */
	static String state() throws Exception {
		f.drainMail();
		try (Connection c = f.db();
				ResultSet r = c.createStatement().executeQuery("""
						SELECT (SELECT md5(coalesce(string_agg(id::text || is_active::text || sessions_valid_from::text || password_hash, ',' ORDER BY id), '')) FROM users)
						    || (SELECT md5(coalesce(string_agg(user_id::text || encode(token_hash, 'hex') || coalesce(used_at::text, ''), ',' ORDER BY user_id, token_hash), '')) FROM password_reset_tokens)
						    || (SELECT md5(coalesce(string_agg(user_id::text || role_id::text, ',' ORDER BY user_id, role_id), '')) FROM user_roles)
						    || (SELECT md5(coalesce(string_agg(role_id::text || permission_id::text || coalesce(board_id::text, ''), ',' ORDER BY role_id, permission_id, board_id), '')) FROM role_permissions)
						    || (SELECT md5(coalesce(string_agg(id::text || slug || name || skin || per_page::text || created_at::text || updated_at::text, ',' ORDER BY id), '')) FROM boards)
						    || (SELECT md5(coalesce(string_agg(key || '=' || value, ',' ORDER BY key), '')) FROM settings)
						    || (SELECT count(*) FROM operation_logs)::text
						""")) {
			r.next();
			return r.getString(1);
		}
	}

	static byte[] png() throws java.io.IOException {
		java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
		javax.imageio.ImageIO.write(new java.awt.image.BufferedImage(4, 3, java.awt.image.BufferedImage.TYPE_INT_ARGB), "png", out);
		return out.toByteArray();
	}

	static TestHttp admin() throws Exception {
		String email = "targets" + SEQ.incrementAndGet() + "@ondolith.test";
		f.user(email, "admin");
		return f.loginAs(email);
	}

	/** 주문번호 꼴의 SQL 비회원 주문(상태 status). 번호를 돌려준다. */
	static String order(String status) throws Exception {
		StringBuilder no = new StringBuilder("20261213-RT");
		long n = SEQ.incrementAndGet();
		for (int i = 0; i < 8; i++) {
			no.append("34679ACDEFGHJKMNPQRTUVWXY".charAt((int) (n % 25)));
			n /= 25;
		}
		f.sql("INSERT INTO orders (order_no, status, subtotal_amount, discount_amount, shipping_fee, total_amount, orderer_email, "
				+ "orderer_phone, receiver_name, receiver_phone, postcode, address1) VALUES (?, ?, 1000, 0, 0, 1000, 'rt-order@ondolith.test', "
				+ "'01000000000', '시험 손님', '01000000000', '01234', '시험시 시험로 1')", no.toString(), status);
		return no.toString();
	}

	/** paid 주문(rt-prod 조합 품목 1개)과 승인 주문결제(SQL). [주문번호, 품목 id]. */
	static String[] paid() throws Exception {
		String no = order("paid");
		String item;
		try (Connection c = f.db();
				PreparedStatement s = c.prepareStatement("WITH i AS (INSERT INTO order_items (order_id, product_id, variant_id, product_name, "
						+ "option_label, unit_price, quantity, discount_amount) SELECT o.id, v.product_id, v.id, '시험', '', 1000, 1, 0 FROM orders o, "
						+ "product_variants v JOIN products p ON p.id = v.product_id WHERE o.order_no = ? AND p.slug = 'rt-prod' RETURNING id, order_id), "
						+ "y AS (INSERT INTO payments (order_id, kind, status, pg, payment_key, amount, approved_at) SELECT order_id, 'order', "
						+ "'approved', 'toss', ?, 1000, now() FROM i) SELECT id FROM i")) {
			s.setString(1, no);
			s.setString(2, "tpay-FAKE-rt" + SEQ.incrementAndGet());
			try (ResultSet r = s.executeQuery()) {
				r.next();
				item = r.getString(1);
			}
		}
		return new String[] { no, item };
	}

	/** paid() 주문의 환불 행 하나(SQL, 금액 1000 — 결제 선점액도 함께 올린다: 거부가 뺀다). [주문번호, 환불 id]. */
	static String[] refundRow(String status) throws Exception {
		String[] o = paid();
		try (Connection c = f.db();
				PreparedStatement s = c.prepareStatement("WITH p AS (UPDATE payments p SET refunded_amount = 1000 FROM orders o "
						+ "WHERE o.id = p.order_id AND o.order_no = ? RETURNING p.id, p.order_id) INSERT INTO refunds (order_id, payment_id, kind, "
						+ "status, requester, amount, request_key, sent_at) SELECT p.order_id, p.id, 'partial', ?, 'admin', 1000, ?, "
						+ "CASE WHEN ? = 'sent' THEN now() END FROM p RETURNING id")) {
			s.setString(1, o[0]);
			s.setString(2, status);
			s.setString(3, UUID.randomUUID().toString());
			s.setString(4, status);
			try (ResultSet r = s.executeQuery()) {
				r.next();
				return new String[] { o[0], r.getString(1) };
			}
		}
	}

	/** paid() 주문을 반품 상태로(SQL — RefundFixture.returnRow, collected 면 구매자 귀책·deduct 0). [주문번호, 반품 id]. */
	static String[] returnRow(String status) throws Exception {
		String[] o = paid();
		boolean collected = status.equals("collected");
		UUID order;
		try (Connection c = f.db(); PreparedStatement s = c.prepareStatement("SELECT id FROM orders WHERE order_no = ?")) {
			s.setString(1, o[0]);
			try (ResultSet r = s.executeQuery()) {
				r.next();
				order = r.getObject(1, UUID.class);
			}
		}
		UUID r = RefundFixture.returnRow(f, order, status, collected ? "buyer" : null, collected ? "deduct" : null, collected ? 0L : null,
				UUID.fromString(o[1]), 1);
		return new String[] { o[0], r.toString() };
	}

	/**
	 * paid() 주문을 교환 status(차액 diff)로(SQL — RefundFixture.exchangeRow). 새 조합은 품목 자신의 조합이다 — rt-prod 에 조합을 더하면 그 뒤
	 * paid() 가 조합 수만큼 품목·결제를 만든다. [주문번호, 교환 id].
	 */
	static String[] exchangeRow(String status, long diff) throws Exception {
		String[] o = paid();
		UUID item = UUID.fromString(o[1]);
		UUID order;
		UUID variant;
		try (Connection c = f.db(); PreparedStatement s = c.prepareStatement("SELECT order_id, variant_id FROM order_items WHERE id = ?")) {
			s.setObject(1, item);
			try (ResultSet r = s.executeQuery()) {
				r.next();
				order = r.getObject(1, UUID.class);
				variant = r.getObject(2, UUID.class);
			}
		}
		return new String[] { o[0], RefundFixture.exchangeRow(f, order, status, item, 1, variant, diff).toString() };
	}

	/** payment_pending 주문과 결과 불명 주문결제(SQL). 그 결제 키의 가짜 조회는 같은 주문번호·금액의 DONE 이다. */
	static UUID unresolved() throws Exception {
		StringBuilder no = new StringBuilder("20261212-");
		long n = SEQ.incrementAndGet();
		for (int i = 0; i < 10; i++) {
			no.append("34679ACDEFGHJKMNPQRTUVWXY".charAt((int) (n % 25)));
			n /= 25;
		}
		String key = "tpay-FAKE-rt" + SEQ.incrementAndGet();
		UUID payment;
		try (Connection c = f.db();
				PreparedStatement s = c.prepareStatement("WITH o AS (INSERT INTO orders (order_no, status, subtotal_amount, "
						+ "discount_amount, shipping_fee, total_amount, orderer_email, orderer_phone, receiver_name, receiver_phone, postcode, "
						+ "address1) VALUES (?, 'payment_pending', 1000, 0, 0, 1000, 'rt-order@ondolith.test', '01000000000', '시험 손님', "
						+ "'01000000000', '01234', '시험시 시험로 1') RETURNING id) INSERT INTO payments (order_id, kind, status, pg, "
						+ "payment_key, amount) SELECT id, 'order', 'pending', 'toss', ?, 1000 FROM o RETURNING id")) {
			s.setString(1, no.toString());
			s.setString(2, key);
			try (ResultSet r = s.executeQuery()) {
				r.next();
				payment = r.getObject(1, UUID.class);
			}
		}
		FakeGateway.onLookup = k -> k.equals(key) ? FakeGateway.done(k, no.toString(), 1000, PaymentGateway.PgState.APPROVED)
				: new PaymentGateway.Outcome.NotFound();
		return payment;
	}

	static Ids ids() throws Exception {
		UUID user = f.user("target" + SEQ.incrementAndGet() + "@ondolith.test");
		try (Connection c = f.db();
				PreparedStatement s = c.prepareStatement(
						"SELECT (SELECT id FROM roles WHERE key = 'editor'), (SELECT id FROM roles WHERE key = 'operator'), "
								+ "(SELECT id FROM pages WHERE slug = 'rt-page'), (SELECT id FROM pages WHERE slug = 'rt-doomed'), "
								+ "(SELECT id FROM menus WHERE title = 'rt-menu'), (SELECT id FROM menus WHERE title = 'rt-doomed-menu'), "
								+ "(SELECT id FROM boards WHERE slug = 'rt-board'), (SELECT id FROM boards WHERE slug = 'rt-doomed-board'), "
								+ "(SELECT id FROM board_fields WHERE key = 'rt_f'), (SELECT id FROM board_fields WHERE key = 'rt_doomed_f'), "
								+ "(SELECT id FROM comments WHERE body = 'rt-c'), (SELECT id FROM comments WHERE body = 'rt-doomed-c'), "
								+ "(SELECT id FROM attachments WHERE original_name = 'rt-doomed-a.txt'), "
								+ "(SELECT post_id FROM comments WHERE body = 'rt-c'), "
								+ "(SELECT id FROM user_fields WHERE key = 'rt_uf'), (SELECT id FROM user_fields WHERE key = 'rt_doomed_uf'), "
								+ "(SELECT id FROM categories WHERE slug = 'rt-cat'), (SELECT id FROM categories WHERE slug = 'rt-doomed-cat'), "
								+ "(SELECT id FROM products WHERE slug = 'rt-prod'), (SELECT id FROM products WHERE slug = 'rt-doomed-prod'), "
								+ "(SELECT v.id FROM product_variants v JOIN products p ON p.id = v.product_id WHERE p.slug = 'rt-prod'), "
								+ "(SELECT id FROM product_images WHERE stored_path = '" + DOOMED_IMAGE + "')");
				ResultSet r = s.executeQuery()) {
			r.next();
			return new Ids(user, r.getObject(1, UUID.class), r.getObject(2, UUID.class), r.getObject(3, UUID.class),
					r.getObject(4, UUID.class), r.getObject(5, UUID.class), r.getObject(6, UUID.class), r.getObject(7, UUID.class),
					r.getObject(8, UUID.class), r.getObject(9, UUID.class), r.getObject(10, UUID.class), r.getObject(11, UUID.class),
					r.getObject(12, UUID.class), r.getObject(13, UUID.class), r.getObject(14, UUID.class), r.getObject(15, UUID.class),
					r.getObject(16, UUID.class), r.getObject(17, UUID.class), r.getObject(18, UUID.class), r.getObject(19, UUID.class),
					r.getObject(20, UUID.class), r.getObject(21, UUID.class), r.getObject(22, UUID.class));
		}
	}

	@Test
	void 상태_문자열은_같으면_같고_사용자_행이_바뀌면_달라진다() throws Exception {
		UUID user = ids().user();
		String before = state();
		assertThat(state()).isEqualTo(before);
		f.sql("UPDATE users SET is_active = false WHERE id = ?", user);
		assertThat(state()).isNotEqualTo(before);
	}

	@Test
	void state_는_발송_큐를_비운_뒤에_센다() throws Exception {
		TestHttp http = admin();
		Call c = call("POST /api/admin/users", ids(), http);
		HttpResponse<String> r = http.post(c.path(), c.body());
		assertThat(r.statusCode()).as(r.body()).isEqualTo(201);
		String id = JSON.readTree(r.body()).get("id").asString();
		state();
		try (Connection db = f.db();
				PreparedStatement s = db.prepareStatement("SELECT count(*) FROM operation_logs WHERE action = 'mail.failed' "
						+ "AND target_id = ? AND summary = 'account_created refused'")) {
			s.setString(1, id);
			try (ResultSet rs = s.executeQuery()) {
				rs.next();
				assertThat(rs.getLong(1)).isEqualTo(1);
			}
		}
	}

	@Test
	void 상태_문자열은_비밀번호_해시나_재설정_토큰이_바뀌면_달라진다() throws Exception {
		UUID user = ids().user();
		String before = state();
		f.sql("UPDATE users SET password_hash = '' WHERE id = ?", user);
		String emptied = state();
		assertThat(emptied).isNotEqualTo(before);
		f.ctx.getBean(PasswordReset.class).issue(user);
		assertThat(state()).isNotEqualTo(emptied);
	}

	@Test
	void 상태_문자열은_설정_행이_바뀌면_달라진다() throws Exception {
		String before = state();
		f.sql("INSERT INTO settings (key, value) VALUES ('rt.probe', '1')");
		assertThat(state()).isNotEqualTo(before);
	}

	@Test
	void 관리자_경로의_GET_이_아닌_처리기는_모두_분류되고_표의_키는_모두_있다() {
		assertThat(unclassified(f.ctx)).isEmpty();
		assertThat(keys(f.ctx)).containsAll(Stream.concat(TARGETS.stream(), NOT_TARGETS.stream()).toList());
	}

	@Test
	void 분류되지_않은_POST_가_있으면_잡아낸다() throws Exception {
		try (AuthFixture other = new AuthFixture().start(false, "--spring.main.sources=fixture.guard.UnclassifiedPostConfig")) {
			assertThat(unclassified(other.ctx)).containsExactly("POST /api/admin/unclassified-probe");
		}
	}

	@Test
	void 대상은_창이_닫히면_재인증_403_이고_DB_가_그대로다() throws Exception {
		for (String key : TARGETS) {
			TestHttp http = admin();
			Ids ids = ids();
			f.reauthAt(http, null);
			String before = state();
			Call c = call(key, ids, http);
			ReauthApiTest.reauthRequired(http.post(c.path(), c.body()));
			assertThat(state()).as(key).isEqualTo(before);
		}
	}

	@Test
	void 대상_아님은_창이_닫혀도_재인증_type_을_내지_않는다() throws Exception {
		for (String key : NOT_TARGETS) {
			TestHttp http = admin();
			f.reauthAt(http, null);
			HttpResponse<String> r;
			if (key.equals("POST /api/admin/pages/media")) {
				// 몸통이 JSON 이 아니라 사진 바이트다(1-C3 스펙 3.1)
				r = http.send("POST", "/api/admin/pages/media", "image/png", png(), false, true);
			}
			else if (key.equals("POST /api/admin/shop/products/{id}/images")) {
				// 상품 사진도 몸통이 사진 바이트다(3-A2 스펙 6절)
				r = http.send("POST", "/api/admin/shop/products/" + ids().product() + "/images", "image/png", png(), false, true);
			}
			else {
				Call c = call(key, ids(), http);
				r = http.post(c.path(), c.body());
			}
			assertThat(r.statusCode()).as(key).isBetween(200, 299);
			assertThat(r.body()).as(key).doesNotContain(ReauthApiTest.URN);
		}
	}
}
