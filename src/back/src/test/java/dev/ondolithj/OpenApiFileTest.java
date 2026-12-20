package dev.ondolithj;

import static org.assertj.core.api.Assertions.assertThat;

import dev.ondolithj.config.ConfigFile;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Iterator;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.context.ConfigurableApplicationContext;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * 두 컨텍스트의 /v3/api-docs 를 합쳐 src/front/openapi.json 으로 쓴다(springdoc 은 시험 의존성만 — 운영 jar 에 없다).
 * 프런트는 이 파일로 타입을 만들고, CI 는 커밋된 파일과 차이가 있으면 실패한다.
 */
@Testcontainers
class OpenApiFileTest {

	static final Path OUT = Path.of("../front/openapi.json");

	@Container
	static PostgreSQLContainer pg = new TestPostgres("postgres:18-alpine");

	@TempDir
	Path dir;

	final JsonMapper json = JsonMapper.builder().enable(SerializationFeature.INDENT_OUTPUT)
		.enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS).build();

	JsonNode docs(ConfigurableApplicationContext ctx) throws Exception {
		return json.readTree(TestHttp.of(ctx).get("/v3/api-docs").body());
	}

	@Test
	void 문서가_세_경로를_담고_snake_case_이다() throws Exception {
		JsonNode install;
		try (var ctx = Launcher.startInstall(dir.resolve("ondolith-j.properties"), "--server.port=0")) {
			install = docs(ctx);
		}
		JsonNode running;
		ConfigFile config = new ConfigFile(pg.getJdbcUrl(), pg.getUsername(), pg.getPassword(),
				URI.create("http://site.ondolith.test"), false, ConfigFile.newSealKey(), dir.resolve("u"), dir.resolve("b"),
				Instant.now());
		// shop 으로 띄운다(3-A1 스펙 8.3) — shop 의 경로는 cms 의 상위집합이다. 처리기 없는 사이트 모듈을 붙여 A-213 관리 경로를 담는다
		// (사이트 API 는 사이트의 것이라 담지 않는다 — 사이트 확장 스펙 4절)
		TestShop.mark(pg.getJdbcUrl(), pg.getUsername(), pg.getPassword());
		try (var ctx = Launcher.startRunning(config, example.empty.EmptySite.class, "--server.port=0")) {
			running = docs(ctx);
		}
		ObjectNode merged = (ObjectNode) install.deepCopy();
		merge((ObjectNode) merged.get("paths"), running.get("paths"));
		merge((ObjectNode) merged.withObject("/components").withObject("/schemas"), running.at("/components/schemas"));
		merged.remove("servers"); // 시험마다 바뀌는 임시 포트
		snakeCase(merged.at("/components/schemas"));
		nullableRefs(merged.at("/components/schemas"));
		problemMembers(merged.at("/components/schemas/ProblemDetail"));
		Files.writeString(OUT, json.writeValueAsString(sorted(merged)) + "\n");

		JsonNode written = json.readTree(Files.readString(OUT));
		assertThat(fieldNames(written.get("paths"))).containsExactly("/api/account/password/complete", "/api/account/password/forgot", "/api/account/password/token", "/api/account/signup", "/api/account/verify", "/api/admin", "/api/admin/app-api", "/api/admin/app-api/keys", "/api/admin/app-api/keys/{id}/revoke", "/api/admin/attachments", "/api/admin/attachments/{id}/delete", "/api/admin/backups", "/api/admin/backups/auto", "/api/admin/backups/{id}", "/api/admin/backups/{id}/download", "/api/admin/boards", "/api/admin/boards/{id}", "/api/admin/boards/{id}/delete", "/api/admin/boards/{id}/fields", "/api/admin/boards/{id}/fields/{fieldId}", "/api/admin/boards/{id}/fields/{fieldId}/delete", "/api/admin/comments", "/api/admin/comments/delete", "/api/admin/comments/{id}", "/api/admin/dashboard", "/api/admin/mail", "/api/admin/mail/test", "/api/admin/menus", "/api/admin/menus/{id}", "/api/admin/menus/{id}/delete", "/api/admin/oplog", "/api/admin/pages", "/api/admin/pages/media", "/api/admin/pages/{id}", "/api/admin/pages/{id}/delete", "/api/admin/pages/{id}/publish", "/api/admin/pages/{id}/unpublish", "/api/admin/posts", "/api/admin/posts/action", "/api/admin/reauth", "/api/admin/roles", "/api/admin/roles/{id}/permissions", "/api/admin/roles/{id}/permissions/revoke", "/api/admin/seo", "/api/admin/settings", "/api/admin/shop/categories", "/api/admin/shop/categories/{id}", "/api/admin/shop/categories/{id}/delete", "/api/admin/shop/images/{id}/delete", "/api/admin/shop/images/{id}/thumb", "/api/admin/shop/orders", "/api/admin/shop/orders/{orderNo}", "/api/admin/shop/orders/{orderNo}/cancel", "/api/admin/shop/orders/{orderNo}/exchanges/{returnId}/collect", "/api/admin/shop/orders/{orderNo}/exchanges/{returnId}/complete", "/api/admin/shop/orders/{orderNo}/exchanges/{returnId}/paid-directly", "/api/admin/shop/orders/{orderNo}/exchanges/{returnId}/payment/recheck", "/api/admin/shop/orders/{orderNo}/exchanges/{returnId}/reject", "/api/admin/shop/orders/{orderNo}/exchanges/{returnId}/waive-difference", "/api/admin/shop/orders/{orderNo}/pick", "/api/admin/shop/orders/{orderNo}/refunds", "/api/admin/shop/orders/{orderNo}/refunds/{refundId}/execute", "/api/admin/shop/orders/{orderNo}/refunds/{refundId}/recheck", "/api/admin/shop/orders/{orderNo}/refunds/{refundId}/reject", "/api/admin/shop/orders/{orderNo}/refunds/{refundId}/resolve", "/api/admin/shop/orders/{orderNo}/returns/{returnId}/collect", "/api/admin/shop/orders/{orderNo}/returns/{returnId}/reject", "/api/admin/shop/orders/{orderNo}/returns/{returnId}/settle", "/api/admin/shop/orders/{orderNo}/shipment", "/api/admin/shop/orders/{orderNo}/transition", "/api/admin/shop/payment", "/api/admin/shop/payment/verify", "/api/admin/shop/payments", "/api/admin/shop/payments/{paymentId}/resolve", "/api/admin/shop/policy", "/api/admin/shop/products", "/api/admin/shop/products/{id}", "/api/admin/shop/products/{id}/delete", "/api/admin/shop/products/{id}/images", "/api/admin/shop/products/{id}/labels", "/api/admin/shop/products/{id}/options", "/api/admin/shop/products/{id}/variants", "/api/admin/shop/stock", "/api/admin/shop/stock/count", "/api/admin/shop/stock/receive", "/api/admin/shop/terms", "/api/admin/shop/webhooks", "/api/admin/site-type", "/api/admin/sms", "/api/admin/sms/test", "/api/admin/social", "/api/admin/storage", "/api/admin/storage/migrate", "/api/admin/storage/verify", "/api/admin/system", "/api/admin/theme-screens", "/api/admin/theme-screens/{key}", "/api/admin/themes", "/api/admin/themes/active", "/api/admin/themes/{key}", "/api/admin/themes/{key}/delete", "/api/admin/turnstile", "/api/admin/user-fields", "/api/admin/user-fields/{id}", "/api/admin/user-fields/{id}/delete", "/api/admin/users", "/api/admin/users/{id}", "/api/admin/users/{id}/activate", "/api/admin/users/{id}/deactivate", "/api/admin/users/{id}/delete", "/api/admin/users/{id}/display-name", "/api/admin/users/{id}/reset-password", "/api/admin/users/{id}/roles", "/api/admin/users/{id}/roles/revoke", "/api/app/auth/code", "/api/app/auth/logout", "/api/app/auth/verify", "/api/attachments/{id}", "/api/attachments/{id}/delete", "/api/auth/login", "/api/auth/logout", "/api/auth/remembered", "/api/auth/social/providers", "/api/auth/social/{provider}", "/api/auth/social/{provider}/callback", "/api/boards/{slug}", "/api/boards/{slug}/media", "/api/boards/{slug}/posts", "/api/boards/{slug}/posts/{id}", "/api/boards/{slug}/posts/{id}/attachments", "/api/boards/{slug}/posts/{id}/comments", "/api/boards/{slug}/posts/{id}/delete", "/api/comments/{id}", "/api/comments/{id}/delete", "/api/health", "/api/home", "/api/install", "/api/me", "/api/me/connections", "/api/me/connections/{provider}", "/api/me/display-name", "/api/me/fields", "/api/me/password", "/api/me/reauth", "/api/me/withdraw", "/api/media/{id}", "/api/media/{id}/thumb", "/api/menus", "/api/pages/{slug}", "/api/search", "/api/shop/cart", "/api/shop/cart/clear", "/api/shop/cart/items", "/api/shop/cart/items/{id}", "/api/shop/cart/items/{id}/delete", "/api/shop/categories", "/api/shop/checkout", "/api/shop/exchange-payments/confirm", "/api/shop/images/{id}", "/api/shop/images/{id}/thumb", "/api/shop/orders", "/api/shop/orders/guest", "/api/shop/orders/{orderNo}", "/api/shop/orders/{orderNo}/cancel", "/api/shop/orders/{orderNo}/confirm", "/api/shop/orders/{orderNo}/exchanges", "/api/shop/orders/{orderNo}/exchanges/{returnId}/payment", "/api/shop/orders/{orderNo}/items/{itemId}/exchange-options", "/api/shop/orders/{orderNo}/payment", "/api/shop/orders/{orderNo}/refunds", "/api/shop/orders/{orderNo}/returns", "/api/shop/payments/confirm", "/api/shop/products", "/api/shop/products/{slug}", "/api/shop/terms/{id}", "/api/site", "/api/theme-screens", "/api/user-fields", "/api/webhooks/payment/{pg}");
		assertThat(fieldNames(written.at("/components/schemas/InstallRequest/properties"))).contains("db_host",
				"admin_password_confirm");
		// 프런트가 응답을 캐스팅하지 않게, 실제로 내는 상태 코드와 Problem Details 본문을 문서에 담는다
		JsonNode responses = written.at("/paths/~1api~1install/post/responses");
		assertThat(fieldNames(responses)).containsExactlyInAnyOrder("202", "400", "403", "404", "409", "422", "500");
		assertThat(responses.at("/202/content").isMissingNode()).isTrue();
		// CSRF 거부도 Problem Details 다(1-A 스펙 6절, SecurityConfig 의 거부 처리기)
		for (String code : java.util.List.of("400", "403", "404", "409", "422", "500")) {
			assertThat(responses.at("/" + code + "/content/application~1problem+json/schema/$ref").asString())
				.as(code).isEqualTo("#/components/schemas/ProblemDetail");
		}
		// 앱 문자 로그인 P-909·A-215(사이트 확장 PR3)
		assertThat(fieldNames(written.at("/paths/~1api~1app~1auth~1code/post/responses"))).containsExactlyInAnyOrder("202", "400", "401", "404", "429");
		assertThat(fieldNames(written.at("/paths/~1api~1app~1auth~1verify/post/responses"))).containsExactlyInAnyOrder("200", "400", "401", "404",
				"429");
		assertThat(fieldNames(written.at("/paths/~1api~1admin~1sms~1test/post/responses"))).containsExactlyInAnyOrder("200", "400", "401", "403",
				"422", "429");
		// 로그인·관리자 API 의 실제 응답 코드(1-A 스펙 6절)
		JsonNode login = written.at("/paths/~1api~1auth~1login/post/responses");
		assertThat(fieldNames(login)).containsExactlyInAnyOrder("204", "401", "403", "422", "429");
		JsonNode admin = written.at("/paths/~1api~1admin/get/responses");
		assertThat(fieldNames(admin)).containsExactlyInAnyOrder("200", "401", "403", "429");
		for (JsonNode r : java.util.List.of(login.get("401"), login.get("429"), admin.get("401"), admin.get("403"))) {
			assertThat(r.at("/content/application~1problem+json/schema/$ref").asString())
				.isEqualTo("#/components/schemas/ProblemDetail");
		}
		// P-104(1-E 스펙 6.4). 502 는 Turnstile 을 확인할 수 없을 때(6-G)
		assertThat(fieldNames(written.at("/paths/~1api~1account~1password~1forgot/post/responses")))
			.containsExactlyInAnyOrder("204", "400", "403", "409", "422", "429", "502");
		// A-402 강제 재설정(1-E 스펙 6.4)
		assertThat(fieldNames(written.at("/paths/~1api~1admin~1users~1{id}~1reset-password/post/responses")))
			.containsExactlyInAnyOrder("204", "401", "403", "404", "409", "429");
		// 옮기기·P-105(1-E 스펙 6.6·6.7)
		assertThat(fieldNames(written.at("/paths/~1api~1account~1password~1token/post/responses")))
			.containsExactlyInAnyOrder("204", "400", "403");
		assertThat(fieldNames(written.at("/paths/~1api~1account~1password~1complete/post/responses")))
			.containsExactlyInAnyOrder("204", "400", "403", "422");
		// A-201(1-B1 스펙 5절)
		JsonNode settings = written.at("/paths/~1api~1admin~1settings/post/responses");
		assertThat(fieldNames(settings)).containsExactlyInAnyOrder("204", "400", "401", "403", "409", "422", "429");
		assertThat(settings.at("/204/content").isMissingNode()).isTrue();
		for (String code : java.util.List.of("401", "403", "422")) {
			assertThat(settings.at("/" + code + "/content/application~1problem+json/schema/$ref").asString())
				.as(code).isEqualTo("#/components/schemas/ProblemDetail");
		}
		// 사업자 정보(3-A1 스펙 3절): 저장은 settings 의 business, 읽기는 /api/site 의 business
		assertThat(settings.at("/422/description").asString()).contains("business");
		assertThat(settings.at("/422/description").asString()).contains("errors.logo", "errors.favicon");
		assertThat(written.at("/components/schemas/SettingsRequest/properties/business/$ref").asString())
			.isEqualTo("#/components/schemas/Business");
		assertThat(written.at("/components/schemas/Site/properties/business/$ref").asString())
			.isEqualTo("#/components/schemas/Business");
		assertThat(fieldNames(written.at("/components/schemas/Business/properties"))).containsExactlyInAnyOrder("name",
				"owner", "reg_no", "sales_no", "address", "phone", "email", "privacy_on", "fax", "hours");
		// 유형 전환(3-A1 스펙 3절). 202 와 204 모두 본문이 없다
		JsonNode siteType = written.at("/paths/~1api~1admin~1site-type/post/responses");
		assertThat(fieldNames(siteType)).containsExactlyInAnyOrder("202", "204", "400", "401", "403", "409", "422", "429");
		for (String code : java.util.List.of("202", "204")) {
			assertThat(siteType.at("/" + code + "/content").isMissingNode()).as(code).isTrue();
		}
		for (String code : java.util.List.of("400", "401", "403", "409", "422", "429")) {
			assertThat(siteType.at("/" + code + "/content/application~1problem+json/schema/$ref").asString())
				.as(code).isEqualTo("#/components/schemas/ProblemDetail");
		}
		assertThat(siteType.at("/422/description").asString()).contains("errors.type");
		assertThat(fieldNames(written.at("/components/schemas/SiteTypeInput/properties"))).containsExactly("type");
		// A-601·A-602(1-B1 스펙 5절)
		JsonNode oplog = written.at("/paths/~1api~1admin~1oplog/get/responses");
		assertThat(fieldNames(oplog)).containsExactlyInAnyOrder("200", "400", "401", "403", "422", "429");
		JsonNode system = written.at("/paths/~1api~1admin~1system/get/responses");
		assertThat(fieldNames(system)).containsExactlyInAnyOrder("200", "401", "403", "429");
		for (JsonNode r : java.util.List.of(oplog.get("400"), oplog.get("422"), system.get("403"))) {
			assertThat(r.at("/content/application~1problem+json/schema/$ref").asString())
				.isEqualTo("#/components/schemas/ProblemDetail");
		}
		// 재인증(1-B2 스펙 3.3·7절)
		JsonNode reauth = written.at("/paths/~1api~1admin~1reauth/post/responses");
		assertThat(fieldNames(reauth)).containsExactlyInAnyOrder("204", "401", "403", "422", "429");
		assertThat(reauth.at("/204/content").isMissingNode()).isTrue();
		for (String code : java.util.List.of("401", "403", "422", "429")) {
			assertThat(reauth.at("/" + code + "/content/application~1problem+json/schema/$ref").asString())
				.as(code).isEqualTo("#/components/schemas/ProblemDetail");
		}
		// A-402 상세·비활성·활성(1-B2 스펙 7절). 409 는 마지막 관리자 잠금(Task 6)
		JsonNode detail = written.at("/paths/~1api~1admin~1users~1{id}/get/responses");
		assertThat(fieldNames(detail)).containsExactlyInAnyOrder("200", "401", "403", "404", "429");
		JsonNode deactivate = written.at("/paths/~1api~1admin~1users~1{id}~1deactivate/post/responses");
		assertThat(fieldNames(deactivate)).containsExactlyInAnyOrder("204", "401", "403", "404", "409", "429");
		JsonNode activate = written.at("/paths/~1api~1admin~1users~1{id}~1activate/post/responses");
		assertThat(fieldNames(activate)).containsExactlyInAnyOrder("204", "401", "403", "404", "429");
		// Q20: 활성화의 403 에 R2
		assertThat(activate.at("/403/description").asString()).contains("R2");
		for (JsonNode r : java.util.List.of(deactivate, activate)) {
			assertThat(r.at("/204/content").isMissingNode()).isTrue();
			for (String code : java.util.List.of("401", "403", "404", "429")) {
				assertThat(r.at("/" + code + "/content/application~1problem+json/schema/$ref").asString())
					.as(code).isEqualTo("#/components/schemas/ProblemDetail");
			}
		}
		assertThat(detail.at("/404/content/application~1problem+json/schema/$ref").asString())
			.isEqualTo("#/components/schemas/ProblemDetail");
		assertThat(fieldNames(written.at("/components/schemas/UserDetail/properties"))).containsExactlyInAnyOrder("id",
				"email", "display_name", "is_active", "created_at", "roles", "assignable_roles", "email_verified_at",
				"password_set", "can_reset_password", "custom_fields");
		// A-402 상세의 회원 항목 값(Phase 2 스펙 8.3, 읽기 전용)
		assertThat(written.at("/components/schemas/UserDetail/properties/custom_fields/items/$ref").asString())
			.isEqualTo("#/components/schemas/UserFieldValue");
		assertThat(fieldNames(written.at("/components/schemas/UserFieldValue/properties"))).containsExactlyInAnyOrder("key",
				"label", "type", "value");
		assertThat(fieldNames(written.at("/components/schemas/RoleRef/properties"))).containsExactlyInAnyOrder("id",
				"key", "name", "is_superuser");
		// A-401 목록·A-402 생성(1-B2 스펙 7절). 생성 본문은 고정 레코드 — 역할·활성 상태·기준 시각 칸이 없다
		JsonNode list = written.at("/paths/~1api~1admin~1users/get/responses");
		assertThat(fieldNames(list)).containsExactlyInAnyOrder("200", "400", "401", "403", "422", "429");
		JsonNode create = written.at("/paths/~1api~1admin~1users/post/responses");
		assertThat(fieldNames(create)).containsExactlyInAnyOrder("201", "400", "401", "403", "409", "422", "429");
		// Q21 해제(1-E 스펙 6.9.4): user.create 권한 그대로 효력 — 403 은 권한 없음·CSRF 뿐이다
		assertThat(create.at("/403/description").asString()).isEqualTo("user.create 권한 없음·CSRF 토큰 없음");
		for (JsonNode r : java.util.List.of(list.get("400"), list.get("422"), create.get("409"), create.get("422"))) {
			assertThat(r.at("/content/application~1problem+json/schema/$ref").asString())
				.isEqualTo("#/components/schemas/ProblemDetail");
		}
		assertThat(fieldNames(written.at("/components/schemas/UserPage/properties"))).containsExactlyInAnyOrder("items",
				"page", "page_size", "has_next");
		assertThat(fieldNames(written.at("/components/schemas/UserItem/properties"))).containsExactlyInAnyOrder("id",
				"email", "display_name", "is_active", "roles", "created_at");
		// 링크 방식 생성 — 비밀번호 칸이 없다(1-E 스펙 6.9.1)
		assertThat(fieldNames(written.at("/components/schemas/CreateUser/properties"))).containsExactlyInAnyOrder("email",
				"display_name");
		assertThat(fieldNames(written.at("/components/schemas/Created/properties"))).containsExactly("id");
		// A-403·A-404·A-405(1-B2 스펙 7절). 빼기의 422 는 칸이 비었을 때(필수)
		JsonNode roles = written.at("/paths/~1api~1admin~1roles/get/responses");
		assertThat(fieldNames(roles)).containsExactlyInAnyOrder("200", "401", "403", "429");
		JsonNode grantPerm = written.at("/paths/~1api~1admin~1roles~1{id}~1permissions/post/responses");
		JsonNode revokePerm = written.at("/paths/~1api~1admin~1roles~1{id}~1permissions~1revoke/post/responses");
		JsonNode grantRole = written.at("/paths/~1api~1admin~1users~1{id}~1roles/post/responses");
		JsonNode revokeRole = written.at("/paths/~1api~1admin~1users~1{id}~1roles~1revoke/post/responses");
		for (JsonNode r : java.util.List.of(grantPerm, revokePerm, grantRole)) {
			assertThat(fieldNames(r)).containsExactlyInAnyOrder("204", "400", "401", "403", "404", "422", "429");
		}
		assertThat(fieldNames(revokeRole)).containsExactlyInAnyOrder("204", "400", "401", "403", "404", "409", "422", "429");
		for (JsonNode r : java.util.List.of(grantPerm, revokePerm, grantRole, revokeRole)) {
			assertThat(r.at("/204/content").isMissingNode()).isTrue();
			for (String code : java.util.List.of("400", "401", "403", "404", "422", "429")) {
				assertThat(r.at("/" + code + "/content/application~1problem+json/schema/$ref").asString())
					.as(code).isEqualTo("#/components/schemas/ProblemDetail");
			}
		}
		assertThat(revokeRole.at("/409/content/application~1problem+json/schema/$ref").asString())
			.isEqualTo("#/components/schemas/ProblemDetail");
		assertThat(roles.at("/403/content/application~1problem+json/schema/$ref").asString())
			.isEqualTo("#/components/schemas/ProblemDetail");
		assertThat(fieldNames(written.at("/components/schemas/RolesView/properties"))).containsExactlyInAnyOrder("roles",
				"permissions", "boards", "theme");
		assertThat(fieldNames(written.at("/components/schemas/RoleView/properties"))).containsExactlyInAnyOrder("id", "key",
				"name", "description", "is_builtin", "is_superuser", "is_assignable", "visitor_only", "permissions");
		assertThat(fieldNames(written.at("/components/schemas/Grant/properties"))).containsExactlyInAnyOrder("key",
				"board_id", "board_name", "theme_key", "theme_screen", "effective");
		assertThat(fieldNames(written.at("/components/schemas/PermissionView/properties"))).containsExactlyInAnyOrder("key",
				"description", "visitor", "scoped");
		assertThat(fieldNames(written.at("/components/schemas/BoardRef/properties"))).containsExactlyInAnyOrder("id",
				"name", "slug");
		assertThat(fieldNames(written.at("/components/schemas/PermissionRequest/properties"))).containsExactly("board_id",
				"permission", "theme_key", "theme_screen");
		assertThat(fieldNames(written.at("/components/schemas/ActiveTheme/properties"))).containsExactly("key", "screens");
		// 6-J3: 테마 화면 저장은 폼이 연 테마 키를 싣고, 지금 테마와 다르면 409 다
		assertThat(fieldNames(written.at("/components/schemas/ScreenInput/properties"))).containsExactly("theme_key", "values");
		assertThat(fieldNames(written.at("/paths/~1api~1admin~1theme-screens~1{key}/post/responses")))
			.containsExactlyInAnyOrder("204", "400", "401", "403", "404", "409", "422", "429");
		// 6-D: 백업 만들기는 202·409, 목록은 상태와 묶음, 파일은 zip 바이트(허락 POST 와 나뉜다)
		assertThat(fieldNames(written.at("/paths/~1api~1admin~1backups/post/responses")))
			.containsExactlyInAnyOrder("202", "401", "403", "409", "429");
		assertThat(fieldNames(written.at("/components/schemas/BackupsView/properties"))).containsExactly("auto", "error", "files", "state");
		assertThat(fieldNames(written.at("/components/schemas/BackupFile/properties"))).containsExactly("auto", "created_at", "id", "size");
		// 6-E: 자동 백업 설정과 마지막·다음 시각(서버 시계), 저장은 superuser + 재인증 + 422
		assertThat(fieldNames(written.at("/components/schemas/AutoView/properties"))).containsExactly("enabled", "failed_at", "failure",
				"hour", "keep", "last_at", "last_where", "next_at", "stale", "zone");
		assertThat(fieldNames(written.at("/components/schemas/AutoRequest/properties"))).containsExactly("enabled", "hour", "keep");
		assertThat(fieldNames(written.at("/paths/~1api~1admin~1backups~1auto/post/responses")))
			.containsExactlyInAnyOrder("204", "400", "401", "403", "422", "429");
		assertThat(written.at("/paths/~1api~1admin~1backups~1{id}/get/responses/200/content/application~1zip/schema/format").asString())
			.isEqualTo("binary");
		assertThat(fieldNames(written.at("/paths/~1api~1admin~1backups~1{id}~1download/post/responses")))
			.containsExactlyInAnyOrder("204", "401", "403", "404", "429");
		// 6-F3: 옮기기는 옮긴 수·남은 수, 거부는 A-210 표대로(일부 실패 502·읽지 못한 폴더 500)
		assertThat(fieldNames(written.at("/components/schemas/MigrateResult/properties"))).containsExactly("left", "moved");
		assertThat(fieldNames(written.at("/paths/~1api~1admin~1storage~1migrate/post/responses")))
			.containsExactlyInAnyOrder("200", "401", "403", "409", "422", "429", "500", "502");
		assertThat(fieldNames(written.at("/components/schemas/RoleRequest/properties"))).containsExactly("role_id");
		// A-302 작성·A-303 발행·발행 취소·P-202 공개 조회(1-C1 스펙 6절). status 는 거절하려고 받는 칸이라 문서에 적지 않는다
		JsonNode createPage = written.at("/paths/~1api~1admin~1pages/post/responses");
		assertThat(fieldNames(createPage)).containsExactlyInAnyOrder("201", "400", "401", "403", "409", "422", "429");
		assertThat(createPage.at("/422/description").asString()).contains("errors.status");
		JsonNode publish = written.at("/paths/~1api~1admin~1pages~1{id}~1publish/post/responses");
		assertThat(fieldNames(publish)).containsExactlyInAnyOrder("204", "400", "401", "403", "404", "409", "422", "429");
		// 1-C2 스펙 6.1·6.5: 발행은 승인자가 읽은 updated_at 을 싣는다
		assertThat(publish.at("/409/description").asString()).contains("예약어").contains("낡은 updated_at");
		assertThat(publish.at("/422/description").asString()).contains("errors.updated_at");
		assertThat(publish.at("/400/description").asString()).contains("형식 불량");
		assertThat(written.at("/paths/~1api~1admin~1pages~1{id}~1publish/post/requestBody/content/application~1json/schema/$ref")
			.asString()).isEqualTo("#/components/schemas/PublishInput");
		assertThat(fieldNames(written.at("/components/schemas/PublishInput/properties"))).containsExactly("updated_at");
		JsonNode unpublish = written.at("/paths/~1api~1admin~1pages~1{id}~1unpublish/post/responses");
		assertThat(fieldNames(unpublish)).containsExactlyInAnyOrder("204", "401", "403", "404", "429");
		JsonNode publicPage = written.at("/paths/~1api~1pages~1{slug}/get/responses");
		assertThat(fieldNames(publicPage)).containsExactlyInAnyOrder("200", "404");
		for (JsonNode r : java.util.List.of(publish, unpublish)) {
			assertThat(r.at("/204/content").isMissingNode()).isTrue();
		}
		for (JsonNode r : java.util.List.of(createPage.get("409"), createPage.get("422"), publish.get("404"),
				publish.get("409"), publish.get("400"), publish.get("422"), unpublish.get("403"), publicPage.get("404"))) {
			assertThat(r.at("/content/application~1problem+json/schema/$ref").asString())
				.isEqualTo("#/components/schemas/ProblemDetail");
		}
		// A-301 목록·A-302 상세·수정·삭제(1-C1 스펙 6절, 17절 1)
		JsonNode listPages = written.at("/paths/~1api~1admin~1pages/get/responses");
		assertThat(fieldNames(listPages)).containsExactlyInAnyOrder("200", "400", "401", "403", "422", "429");
		JsonNode detailPage = written.at("/paths/~1api~1admin~1pages~1{id}/get/responses");
		assertThat(fieldNames(detailPage)).containsExactlyInAnyOrder("200", "401", "403", "404", "429");
		assertThat(detailPage.at("/403/description").asString()).isEqualTo("page.view 권한 없음");
		JsonNode updatePage = written.at("/paths/~1api~1admin~1pages~1{id}/post/responses");
		assertThat(fieldNames(updatePage)).containsExactlyInAnyOrder("204", "400", "401", "403", "404", "409", "422", "429");
		assertThat(updatePage.at("/403/description").asString()).contains("발행본인데 page.publish 없음");
		assertThat(updatePage.at("/422/description").asString()).contains("errors.status", "errors.template");
		JsonNode deletePage = written.at("/paths/~1api~1admin~1pages~1{id}~1delete/post/responses");
		assertThat(fieldNames(deletePage)).containsExactlyInAnyOrder("204", "401", "403", "404", "429");
		assertThat(deletePage.at("/403/description").asString()).contains("발행본인데 page.publish 없음");
		for (JsonNode r : java.util.List.of(updatePage, deletePage)) {
			assertThat(r.at("/204/content").isMissingNode()).isTrue();
		}
		for (JsonNode r : java.util.List.of(listPages.get("400"), listPages.get("422"), detailPage.get("404"),
				updatePage.get("403"), updatePage.get("404"), updatePage.get("409"), updatePage.get("422"),
				deletePage.get("404"))) {
			assertThat(r.at("/content/application~1problem+json/schema/$ref").asString())
				.isEqualTo("#/components/schemas/ProblemDetail");
		}
		assertThat(fieldNames(written.at("/components/schemas/PageList/properties"))).containsExactlyInAnyOrder("items",
				"page", "page_size", "has_next");
		assertThat(fieldNames(written.at("/components/schemas/PageItem/properties"))).containsExactlyInAnyOrder("id",
				"slug", "title", "status", "template", "updated_at");
		assertThat(fieldNames(written.at("/components/schemas/PageDetail/properties"))).containsExactlyInAnyOrder("id",
				"slug", "title", "body_html", "template", "status", "created_at", "updated_at");
		assertThat(fieldNames(written.at("/components/schemas/PageInput/properties"))).containsExactlyInAnyOrder("slug",
				"title", "body_html", "template");
		assertThat(fieldNames(written.at("/components/schemas/PublicPage/properties"))).containsExactlyInAnyOrder("slug",
				"title", "body_html", "template");
		// 공개 게시판 정의(Phase 2 스펙 2.3). 못 읽음은 없는 게시판과 같은 404 다
		JsonNode publicBoard = written.at("/paths/~1api~1boards~1{slug}/get/responses");
		assertThat(fieldNames(publicBoard)).containsExactlyInAnyOrder("200", "404");
		assertThat(publicBoard.at("/404/content/application~1problem+json/schema/$ref").asString())
			.isEqualTo("#/components/schemas/ProblemDetail");
		assertThat(fieldNames(written.at("/components/schemas/PublicBoard/properties"))).containsExactlyInAnyOrder("slug",
				"name", "skin", "per_page", "allow_secret", "allow_comments", "list_style", "allow_attachments", "fields", "can");
		assertThat(written.at("/components/schemas/PublicBoard/properties/fields/items/$ref").asString())
			.isEqualTo("#/components/schemas/PublicField");
		assertThat(fieldNames(written.at("/components/schemas/PublicField/properties"))).containsExactlyInAnyOrder("key", "label",
				"type", "required", "show_in_list", "options");
		assertThat(written.at("/components/schemas/PublicBoard/properties/can/$ref").asString())
			.isEqualTo("#/components/schemas/BoardCan");
		assertThat(fieldNames(written.at("/components/schemas/BoardCan/properties"))).containsExactly("comment", "write");
		// 공개 글 목록·보기(Phase 2 스펙 3.3). 못 읽음·다른 게시판의 슬러그는 없는 것과 같은 404 다. 목록만 IP 한도 429(4-B PB-3)
		assertThat(fieldNames(written.at("/paths/~1api~1boards~1{slug}~1posts/get/responses"))).containsExactlyInAnyOrder("200",
				"404", "429");
		assertThat(fieldNames(written.at("/paths/~1api~1boards~1{slug}~1posts~1{id}/get/responses")))
			.containsExactlyInAnyOrder("200", "404");
		for (String path : java.util.List.of("/paths/~1api~1boards~1{slug}~1posts/get/responses",
				"/paths/~1api~1boards~1{slug}~1posts~1{id}/get/responses")) {
			JsonNode r = written.at(path);
			assertThat(r.at("/404/content/application~1problem+json/schema/$ref").asString()).as(path)
				.isEqualTo("#/components/schemas/ProblemDetail");
		}
		assertThat(fieldNames(written.at("/components/schemas/PostList/properties"))).containsExactlyInAnyOrder("items",
				"total", "capped", "page", "last_page");
		assertThat(fieldNames(written.at("/components/schemas/PostItem/properties"))).containsExactlyInAnyOrder("id",
				"title", "author_name", "created_at", "view_count", "pinned", "secret", "fields", "comment_count", "cover",
				"has_attachments");
		assertThat(written.at("/components/schemas/PostItem/properties/author_name").toString()).contains("null");
		assertThat(written.at("/components/schemas/PostItem/properties/cover").toString()).contains("null");
		// 통합 검색 P-212(Phase 2 스펙 7.2). 낱말이 없으면 422 errors.q
		JsonNode search = written.at("/paths/~1api~1search/get/responses");
		assertThat(fieldNames(search)).containsExactlyInAnyOrder("200", "422", "429");
		assertThat(search.at("/422/content/application~1problem+json/schema/$ref").asString())
			.isEqualTo("#/components/schemas/ProblemDetail");
		assertThat(fieldNames(written.at("/components/schemas/SearchList/properties"))).containsExactlyInAnyOrder("items", "total",
				"capped", "page", "last_page");
		assertThat(fieldNames(written.at("/components/schemas/SearchItem/properties"))).containsExactlyInAnyOrder("board_slug",
				"board_name", "id", "title", "snippet", "author_name", "created_at");
		assertThat(written.at("/components/schemas/SearchItem/properties/author_name").toString()).contains("null");
		// 공개 댓글 목록(Phase 2 스펙 5.3). 못 읽는 글·다른 게시판의 슬러그는 없는 글과 같은 404 다
		JsonNode comments = written.at("/paths/~1api~1boards~1{slug}~1posts~1{id}~1comments/get/responses");
		assertThat(fieldNames(comments)).containsExactlyInAnyOrder("200", "404");
		assertThat(comments.at("/404/content/application~1problem+json/schema/$ref").asString())
			.isEqualTo("#/components/schemas/ProblemDetail");
		assertThat(fieldNames(written.at("/components/schemas/CommentList/properties"))).containsExactly("items");
		assertThat(fieldNames(written.at("/components/schemas/CommentItem/properties"))).containsExactlyInAnyOrder("id",
				"parent_id", "author_name", "body", "created_at", "updated_at", "deleted", "can");
		for (String nullable : java.util.List.of("parent_id", "author_name")) {
			assertThat(written.at("/components/schemas/CommentItem/properties/" + nullable).toString()).as(nullable).contains("null");
		}
		assertThat(fieldNames(written.at("/components/schemas/CommentCan/properties"))).containsExactly("edit");
		// 공개 댓글 쓰기(Phase 2 스펙 5.3). 요청 레코드는 받을 칸만이다(1.7) — 수정은 본문 하나
		assertThat(fieldNames(written.at("/paths/~1api~1boards~1{slug}~1posts~1{id}~1comments"))).containsExactlyInAnyOrder("get",
				"post");
		assertThat(fieldNames(written.at("/components/schemas/CommentInput/properties"))).containsExactlyInAnyOrder("body",
				"parent_id", "website-url", "cf-turnstile-response");
		assertThat(fieldNames(written.at("/components/schemas/CommentBody/properties"))).containsExactly("body");
		assertThat(fieldNames(written.at("/components/schemas/CommentCreated/properties"))).containsExactly("id");
		// A-308 댓글 관리(Phase 2 스펙 5.3). boards 는 조정할 수 있는 게시판만, 툼스톤에도 작성자 이름(해석 14)
		assertThat(fieldNames(written.at("/paths/~1api~1admin~1comments/get/responses"))).containsExactlyInAnyOrder("200", "400",
				"401", "403", "429");
		assertThat(fieldNames(written.at("/paths/~1api~1admin~1comments~1delete/post/responses"))).containsExactlyInAnyOrder("204",
				"400", "401", "403", "404", "422", "429");
		assertThat(fieldNames(written.at("/paths/~1api~1admin~1comments~1{id}/post/responses"))).containsExactlyInAnyOrder("204",
				"400", "401", "403", "404", "409", "422", "429");
		assertThat(fieldNames(written.at("/components/schemas/ModList/properties"))).containsExactlyInAnyOrder("boards", "items",
				"next");
		assertThat(written.at("/components/schemas/ModList/properties/next").toString()).contains("null");
		assertThat(fieldNames(written.at("/components/schemas/ModBoard/properties"))).containsExactlyInAnyOrder("id", "name");
		assertThat(fieldNames(written.at("/components/schemas/ModItem/properties"))).containsExactlyInAnyOrder("id", "post_id",
				"post_title", "author_name", "body", "created_at", "deleted");
		assertThat(written.at("/components/schemas/ModItem/properties/author_name").toString()).contains("null");
		assertThat(fieldNames(written.at("/components/schemas/CommentIds/properties"))).containsExactly("ids");
		assertThat(written.at("/paths/~1api~1admin~1comments~1{id}/post/requestBody/content/application~1json/schema/$ref")
			.asString()).isEqualTo("#/components/schemas/CommentBody");
		assertThat(fieldNames(written.at("/components/schemas/PostDetail/properties"))).containsExactlyInAnyOrder("id",
				"title", "body_html", "author_name", "created_at", "updated_at", "view_count", "pinned", "secret", "custom_fields",
				"attachments", "can");
		assertThat(written.at("/components/schemas/PostDetail/properties/attachments/items/$ref").asString())
			.isEqualTo("#/components/schemas/AttachmentItem");
		// 내려받기·자기 첨부 지우기(2-E2 스펙 6.3)
		assertThat(fieldNames(written.at("/paths/~1api~1attachments~1{id}/get/responses"))).containsExactlyInAnyOrder("200", "404");
		assertThat(fieldNames(written.at("/paths/~1api~1attachments~1{id}~1delete/post/responses")))
			.containsExactlyInAnyOrder("204", "401", "403", "404");
		// A-309(2-E2 스펙 6.3). 응답 레코드 이름은 A-308 의 ModItem·ModList 와 겹치지 않는다
		assertThat(fieldNames(written.at("/paths/~1api~1admin~1attachments/get/responses"))).containsExactlyInAnyOrder("200", "400",
				"401", "403", "429");
		assertThat(fieldNames(written.at("/paths/~1api~1admin~1attachments~1{id}~1delete/post/responses")))
			.containsExactlyInAnyOrder("204", "401", "403", "404", "429");
		assertThat(fieldNames(written.at("/components/schemas/AttachmentModItem/properties"))).containsExactlyInAnyOrder("id",
				"post_id", "post_title", "name", "size", "created_at");
		assertThat(fieldNames(written.at("/components/schemas/AttachmentModList/properties"))).containsExactlyInAnyOrder("boards",
				"items", "next");
		// A-307(Phase 2 스펙 7.2). 응답 레코드 이름은 A-308·A-309 와 겹치지 않는다. 요청은 받을 칸만이다(1.7)
		assertThat(fieldNames(written.at("/paths/~1api~1admin~1posts/get/responses"))).containsExactlyInAnyOrder("200", "400", "401",
				"403", "429");
		assertThat(fieldNames(written.at("/paths/~1api~1admin~1posts~1action/post/responses"))).containsExactlyInAnyOrder("204",
				"400", "401", "403", "404", "422", "429");
		assertThat(fieldNames(written.at("/components/schemas/PostModItem/properties"))).containsExactlyInAnyOrder("id", "board_id",
				"title", "author_name", "status", "pinned", "secret", "created_at");
		assertThat(written.at("/components/schemas/PostModItem/properties/author_name").toString()).contains("null");
		assertThat(fieldNames(written.at("/components/schemas/PostModList/properties"))).containsExactlyInAnyOrder("boards", "items",
				"next");
		assertThat(written.at("/components/schemas/PostModList/properties/next").toString()).contains("null");
		assertThat(fieldNames(written.at("/components/schemas/PostAction/properties"))).containsExactlyInAnyOrder("ids", "action",
				"target_board_id");
		// 커스텀 필드 값은 키·값을 받는 객체다(2-C 계획 Task 3) — additionalProperties 가 있고 false 가 아니다
		for (String values : java.util.List.of("PostItem/properties/fields", "PostDetail/properties/custom_fields",
				"PostInput/properties/custom_fields", "MyFields/properties/values", "MyFieldsInput/properties/custom_fields",
				"SignupInput/properties/custom_fields")) {
			JsonNode v = written.at("/components/schemas/" + values);
			assertThat(v.path("type").asString()).as(values).isEqualTo("object");
			assertThat(v.has("additionalProperties")).as(values).isTrue();
			assertThat(v.get("additionalProperties").isBoolean() && !v.get("additionalProperties").asBoolean()).as(values).isFalse();
		}
		assertThat(written.at("/components/schemas/PostDetail/properties/author_name").toString()).contains("null");
		assertThat(fieldNames(written.at("/components/schemas/PostCan/properties"))).containsExactly("edit");
		// 공개 글 쓰기(Phase 2 스펙 3.3). 요청 레코드는 받을 칸만이다(1.7)
		assertThat(fieldNames(written.at("/paths/~1api~1boards~1{slug}~1posts"))).containsExactlyInAnyOrder("get", "post");
		assertThat(fieldNames(written.at("/components/schemas/PostInput/properties"))).containsExactlyInAnyOrder("title",
				"body_html", "secret", "custom_fields", "website-url", "cf-turnstile-response");
		assertThat(fieldNames(written.at("/components/schemas/PostCreated/properties"))).containsExactly("id");
		// A-304 목록·상세, A-305 만들기(Phase 2 스펙 2.3)
		assertThat(fieldNames(written.at("/components/schemas/BoardList/properties"))).containsExactly("items");
		assertThat(fieldNames(written.at("/components/schemas/BoardItem/properties"))).containsExactlyInAnyOrder("id",
				"slug", "name", "grant_count", "post_count");
		assertThat(fieldNames(written.at("/components/schemas/BoardDetail/properties"))).containsExactlyInAnyOrder("id",
				"slug", "name", "skin", "per_page", "grant_count", "allow_secret", "allow_comments", "list_style", "allow_attachments",
				"post_count");
		assertThat(fieldNames(written.at("/components/schemas/CreateBoard/properties"))).containsExactlyInAnyOrder("name",
				"slug", "skin", "per_page", "preset", "allow_secret", "allow_comments", "list_style", "allow_attachments");
		assertThat(fieldNames(written.at("/components/schemas/BoardCreated/properties"))).containsExactly("id");
		assertThat(fieldNames(written.at("/components/schemas/BoardInput/properties"))).containsExactlyInAnyOrder("name",
				"slug", "skin", "per_page", "allow_secret", "allow_comments", "list_style", "allow_attachments");
		// A-306 필드 정의(Phase 2 스펙 4.3)
		assertThat(fieldNames(written.at("/paths/~1api~1admin~1boards~1{id}~1fields"))).containsExactlyInAnyOrder("get", "post");
		assertThat(fieldNames(written.at("/paths/~1api~1admin~1boards~1{id}~1fields~1{fieldId}/post/responses")))
			.containsExactlyInAnyOrder("204", "400", "401", "403", "404", "409", "422", "429");
		assertThat(fieldNames(written.at("/components/schemas/FieldList/properties"))).containsExactly("items");
		assertThat(fieldNames(written.at("/components/schemas/FieldItem/properties"))).containsExactlyInAnyOrder("id", "key",
				"label", "type", "required", "show_in_list", "options", "sort_order");
		assertThat(fieldNames(written.at("/components/schemas/FieldInput/properties"))).containsExactlyInAnyOrder("key", "label",
				"type", "required", "show_in_list", "options", "sort_order");
		assertThat(fieldNames(written.at("/components/schemas/FieldCreated/properties"))).containsExactly("id");
		// A-406 회원 항목 정의(Phase 2 스펙 8.3). 만들기에는 404 가 없다(게시판이 없다)
		assertThat(fieldNames(written.at("/paths/~1api~1admin~1user-fields"))).containsExactlyInAnyOrder("get", "post");
		assertThat(fieldNames(written.at("/paths/~1api~1admin~1user-fields/get/responses")))
			.containsExactlyInAnyOrder("200", "401", "403", "429");
		assertThat(fieldNames(written.at("/paths/~1api~1admin~1user-fields/post/responses")))
			.containsExactlyInAnyOrder("201", "400", "401", "403", "409", "422", "429");
		assertThat(fieldNames(written.at("/paths/~1api~1admin~1user-fields~1{id}/post/responses")))
			.containsExactlyInAnyOrder("204", "400", "401", "403", "404", "409", "422", "429");
		assertThat(fieldNames(written.at("/paths/~1api~1admin~1user-fields~1{id}~1delete/post/responses")))
			.containsExactlyInAnyOrder("204", "401", "403", "404", "429");
		assertThat(fieldNames(written.at("/components/schemas/UserFieldList/properties"))).containsExactly("items");
		assertThat(fieldNames(written.at("/components/schemas/UserFieldItem/properties"))).containsExactlyInAnyOrder("id", "key",
				"label", "type", "required", "options", "sort_order");
		assertThat(fieldNames(written.at("/components/schemas/UserFieldInput/properties"))).containsExactlyInAnyOrder("key",
				"label", "type", "required", "options", "sort_order");
		// 내 정보 항목(8.3 P-108)·가입의 항목 값(8.3). 요청 레코드는 받을 칸만이다(1.7)
		assertThat(fieldNames(written.at("/paths/~1api~1me~1fields/get/responses"))).containsExactlyInAnyOrder("200", "401");
		assertThat(fieldNames(written.at("/paths/~1api~1me~1fields/post/responses")))
			.containsExactlyInAnyOrder("204", "400", "401", "403", "422");
		assertThat(fieldNames(written.at("/components/schemas/MyFields/properties"))).containsExactlyInAnyOrder("fields", "values");
		assertThat(written.at("/components/schemas/MyFields/properties/fields/items/$ref").asString())
			.isEqualTo("#/components/schemas/ProfileField");
		assertThat(fieldNames(written.at("/components/schemas/MyFieldsInput/properties"))).containsExactly("custom_fields");
		assertThat(fieldNames(written.at("/components/schemas/SignupInput/properties"))).containsExactlyInAnyOrder("email",
				"display_name", "password", "custom_fields", "website-url", "cf-turnstile-response");
		assertThat(written.at("/paths/~1api~1account~1signup/post/responses/422/description").asString()).contains("custom_fields");
		// 공개 회원 항목 정의(8.3). 칸 다섯 — id·sort_order·show_in_list 가 없다
		assertThat(fieldNames(written.at("/paths/~1api~1user-fields/get/responses"))).containsExactly("200");
		assertThat(fieldNames(written.at("/components/schemas/ProfileFieldList/properties"))).containsExactly("items");
		assertThat(fieldNames(written.at("/components/schemas/ProfileField/properties"))).containsExactlyInAnyOrder("key",
				"label", "type", "required", "options");
		// 공개 메뉴(1-C4 스펙 5.3). 인자가 없고 200 하나, url 은 null 일 수 있다
		JsonNode publicMenus = written.at("/paths/~1api~1menus/get");
		assertThat(fieldNames(publicMenus.get("responses"))).containsExactly("200");
		assertThat(publicMenus.at("/parameters").isMissingNode()).isTrue();
		assertThat(fieldNames(written.at("/components/schemas/Menus/properties"))).containsExactly("items");
		assertThat(fieldNames(written.at("/components/schemas/MenuNode/properties"))).containsExactlyInAnyOrder("title",
				"url", "children");
		assertThat(written.at("/components/schemas/MenuNode/properties/url").toString()).contains("null");
		assertThat(written.at("/components/schemas/MenuNode/properties/children/items/$ref").asString())
			.isEqualTo("#/components/schemas/MenuNode");
		// 공개 /api/site 의 테마(1-D 스펙 5.1). colors 는 null 일 수 있고, 색 키는 선언과 같은 하이픈 이름이다
		assertThat(fieldNames(written.at("/paths/~1api~1site/get/responses"))).containsExactly("200");
		assertThat(fieldNames(written.at("/components/schemas/Site/properties"))).containsExactly("business", "description",
				"email_verification_required", "favicon", "ga4_id", "hidden_menus", "kakao_map_key", "logo", "mail_available", "menu_choices", "name", "order_view",
				"signup_closed", "signup_method", "signup_open", "theme", "turnstile_site_key", "type");
		// 6-I 로고·파비콘: 사진이 없으면 null. 6-G Turnstile 사이트 키·GA4 측정 ID, 6-H 카카오맵 키: 꺼져 있으면 null
		for (String k : java.util.List.of("logo", "favicon", "turnstile_site_key", "ga4_id", "kakao_map_key")) {
			assertThat(written.at("/components/schemas/Site/properties/" + k).toString()).as(k).contains("null");
		}
		assertThat(written.at("/components/schemas/Site/properties/theme/$ref").asString())
			.isEqualTo("#/components/schemas/SiteTheme");
		assertThat(fieldNames(written.at("/components/schemas/SiteTheme/properties"))).containsExactlyInAnyOrder("key",
				"base", "colors", "font", "density", "radius", "layout");
		assertThat(written.at("/components/schemas/SiteTheme/properties/colors/oneOf/0/$ref").asString())
			.isEqualTo("#/components/schemas/Colors");
		assertThat(written.at("/components/schemas/SiteTheme/properties/colors/oneOf/1/type").asString()).isEqualTo("null");
		assertThat(written.at("/components/schemas/SiteTheme/properties/layout/$ref").asString())
			.isEqualTo("#/components/schemas/Layout");
		assertThat(fieldNames(written.at("/components/schemas/Colors/properties"))).containsExactlyInAnyOrder("background",
				"foreground", "muted", "muted-foreground", "primary", "primary-foreground", "border");
		assertThat(fieldNames(written.at("/components/schemas/Layout/properties"))).containsExactlyInAnyOrder("header",
				"menu");
		// A-202 테마 목록·활성 교체(1-D 스펙 5.2)
		JsonNode listThemes = written.at("/paths/~1api~1admin~1themes/get/responses");
		assertThat(fieldNames(listThemes)).containsExactlyInAnyOrder("200", "401", "403", "429");
		JsonNode activateTheme = written.at("/paths/~1api~1admin~1themes~1active/post/responses");
		assertThat(fieldNames(activateTheme)).containsExactlyInAnyOrder("204", "400", "401", "403", "404", "422", "429");
		assertThat(activateTheme.at("/204/content").isMissingNode()).isTrue();
		assertThat(activateTheme.at("/422/description").asString()).contains("errors.key");
		for (JsonNode r : java.util.List.of(listThemes.get("403"), activateTheme.get("400"), activateTheme.get("404"),
				activateTheme.get("422"))) {
			assertThat(r.at("/content/application~1problem+json/schema/$ref").asString())
				.isEqualTo("#/components/schemas/ProblemDetail");
		}
		assertThat(written.at("/paths/~1api~1admin~1themes~1active/post/requestBody/content/application~1json/schema/$ref")
			.asString()).isEqualTo("#/components/schemas/ActivateInput");
		assertThat(fieldNames(written.at("/components/schemas/ActivateInput/properties"))).containsExactly("key");
		assertThat(fieldNames(written.at("/components/schemas/ThemeList/properties"))).containsExactlyInAnyOrder("items",
				"active_key", "effective_key", "dev_build");
		assertThat(written.at("/components/schemas/ThemeList/properties/items/items/$ref").asString())
			.isEqualTo("#/components/schemas/ThemeRow");
		assertThat(fieldNames(written.at("/components/schemas/ThemeRow/properties"))).containsExactlyInAnyOrder("key",
				"name", "author", "version", "builtin", "state");
		// A-203 올리기·지우기·상세(1-D 스펙 5.2 1-D3 셋)
		JsonNode uploadTheme = written.at("/paths/~1api~1admin~1themes/post");
		assertThat(fieldNames(uploadTheme.get("responses"))).containsExactlyInAnyOrder("201", "400", "401", "403", "409", "413",
				"422", "429");
		assertThat(uploadTheme.at("/responses/201/content/*~1*/schema/$ref").asString()).isEqualTo("#/components/schemas/Uploaded");
		assertThat(uploadTheme.at("/responses/403/description").asString()).contains("재인증");
		assertThat(uploadTheme.at("/responses/422/description").asString()).contains("errors.key").contains("colors.primary");
		// 본문은 Jackson 노드 타입이 아니라 닫히지 않은 객체다(생성 타입에 JsonNode 의 getter 가 새지 않게)
		assertThat(uploadTheme.at("/requestBody/content/application~1json/schema/type").asString()).isEqualTo("object");
		assertThat(uploadTheme.at("/requestBody/content/application~1json/schema/additionalProperties").asBoolean()).isTrue();
		assertThat(written.at("/components/schemas/JsonNode").isMissingNode()).isTrue();
		assertThat(fieldNames(written.at("/components/schemas/Uploaded/properties"))).containsExactly("key");
		JsonNode deleteTheme = written.at("/paths/~1api~1admin~1themes~1{key}~1delete/post/responses");
		assertThat(fieldNames(deleteTheme)).containsExactlyInAnyOrder("204", "401", "403", "404", "409", "429");
		assertThat(deleteTheme.at("/204/content").isMissingNode()).isTrue();
		JsonNode themeDetail = written.at("/paths/~1api~1admin~1themes~1{key}/get/responses");
		assertThat(fieldNames(themeDetail)).containsExactlyInAnyOrder("200", "401", "403", "404", "429");
		assertThat(themeDetail.at("/200/content/*~1*/schema/$ref").asString()).isEqualTo("#/components/schemas/ThemeDetail");
		assertThat(fieldNames(written.at("/components/schemas/ThemeDetail/properties"))).containsExactlyInAnyOrder("key", "name",
				"state", "theme");
		assertThat(written.at("/components/schemas/ThemeDetail/properties/theme/oneOf/0/$ref").asString())
			.isEqualTo("#/components/schemas/SiteTheme");
		assertThat(written.at("/components/schemas/ThemeDetail/properties/theme/oneOf/1/type").asString()).isEqualTo("null");
		// A-204 메뉴(1-C4 스펙 5.1). 목록은 평면, 추가의 422 에 100개 상한
		JsonNode listMenus = written.at("/paths/~1api~1admin~1menus/get/responses");
		assertThat(fieldNames(listMenus)).containsExactlyInAnyOrder("200", "401", "403", "429");
		JsonNode createMenu = written.at("/paths/~1api~1admin~1menus/post/responses");
		assertThat(fieldNames(createMenu)).containsExactlyInAnyOrder("201", "400", "401", "403", "422", "429");
		assertThat(createMenu.at("/422/description").asString()).contains("100개 상한").contains("errors.sort_order");
		JsonNode updateMenu = written.at("/paths/~1api~1admin~1menus~1{id}/post/responses");
		assertThat(fieldNames(updateMenu)).containsExactlyInAnyOrder("204", "400", "401", "403", "404", "422", "429");
		assertThat(updateMenu.at("/422/description").asString()).contains("errors.sort_order");
		JsonNode deleteMenu = written.at("/paths/~1api~1admin~1menus~1{id}~1delete/post/responses");
		assertThat(fieldNames(deleteMenu)).containsExactlyInAnyOrder("204", "401", "403", "404", "429");
		for (JsonNode r : java.util.List.of(updateMenu, deleteMenu)) {
			assertThat(r.at("/204/content").isMissingNode()).isTrue();
		}
		for (JsonNode r : java.util.List.of(listMenus.get("403"), createMenu.get("400"), createMenu.get("422"),
				updateMenu.get("404"), updateMenu.get("422"), deleteMenu.get("404"))) {
			assertThat(r.at("/content/application~1problem+json/schema/$ref").asString())
				.isEqualTo("#/components/schemas/ProblemDetail");
		}
		assertThat(written.at("/paths/~1api~1admin~1menus/post/requestBody/content/application~1json/schema/$ref")
			.asString()).isEqualTo("#/components/schemas/MenuInput");
		assertThat(fieldNames(written.at("/components/schemas/MenuInput/properties"))).containsExactlyInAnyOrder("title",
				"url", "parent_id", "sort_order");
		assertThat(written.at("/components/schemas/MenuInput/properties/sort_order/type").asString()).isEqualTo("integer");
		assertThat(fieldNames(written.at("/components/schemas/MenuList/properties"))).containsExactly("items");
		assertThat(fieldNames(written.at("/components/schemas/MenuItem/properties"))).containsExactlyInAnyOrder("id",
				"title", "url", "parent_id", "sort_order");
		// A-509 카테고리(3-A1 스펙 3절). 만들기 201 은 Created(id), 고치기 본문에는 slug 가 없다
		JsonNode listCategories = written.at("/paths/~1api~1admin~1shop~1categories/get/responses");
		assertThat(fieldNames(listCategories)).containsExactlyInAnyOrder("200", "401", "403", "429");
		JsonNode createCategory = written.at("/paths/~1api~1admin~1shop~1categories/post/responses");
		assertThat(fieldNames(createCategory)).containsExactlyInAnyOrder("201", "400", "401", "403", "409", "422", "429");
		assertThat(createCategory.at("/201/content/*~1*/schema/$ref").asString()).isEqualTo("#/components/schemas/Created");
		JsonNode updateCategory = written.at("/paths/~1api~1admin~1shop~1categories~1{id}/post/responses");
		assertThat(fieldNames(updateCategory)).containsExactlyInAnyOrder("204", "400", "401", "403", "404", "422", "429");
		JsonNode deleteCategory = written.at("/paths/~1api~1admin~1shop~1categories~1{id}~1delete/post/responses");
		assertThat(fieldNames(deleteCategory)).containsExactlyInAnyOrder("204", "401", "403", "404", "409", "429");
		for (JsonNode r : java.util.List.of(updateCategory, deleteCategory)) {
			assertThat(r.at("/204/content").isMissingNode()).isTrue();
		}
		for (JsonNode r : java.util.List.of(listCategories.get("403"), createCategory.get("409"), createCategory.get("422"),
				updateCategory.get("404"), updateCategory.get("422"), deleteCategory.get("404"), deleteCategory.get("409"))) {
			assertThat(r.at("/content/application~1problem+json/schema/$ref").asString())
				.isEqualTo("#/components/schemas/ProblemDetail");
		}
		assertThat(fieldNames(written.at("/components/schemas/CategoryList/properties"))).containsExactly("items");
		assertThat(fieldNames(written.at("/components/schemas/CategoryItem/properties"))).containsExactlyInAnyOrder("id",
				"name", "slug", "parent_id", "sort_order");
		assertThat(fieldNames(written.at("/components/schemas/CategoryInput/properties"))).containsExactlyInAnyOrder("name",
				"slug", "parent_id", "sort_order");
		assertThat(written.at("/components/schemas/CategoryInput/properties/sort_order/type").asString()).isEqualTo("integer");
		assertThat(fieldNames(written.at("/components/schemas/CategoryUpdate/properties"))).containsExactlyInAnyOrder("name",
				"parent_id", "sort_order");
		// A-501 목록·A-502 상세(3-A2 스펙 3절). 상세는 편집 화면 전부와 체크박스를 그릴 전체 카테고리(CategoryItem)를 싣는다
		JsonNode listProducts = written.at("/paths/~1api~1admin~1shop~1products/get/responses");
		assertThat(fieldNames(listProducts)).containsExactlyInAnyOrder("200", "400", "401", "403", "422", "429");
		JsonNode productDetail = written.at("/paths/~1api~1admin~1shop~1products~1{id}/get/responses");
		assertThat(fieldNames(productDetail)).containsExactlyInAnyOrder("200", "401", "403", "404", "429");
		for (JsonNode r : java.util.List.of(listProducts.get("400"), listProducts.get("422"), productDetail.get("403"),
				productDetail.get("404"))) {
			assertThat(r.at("/content/application~1problem+json/schema/$ref").asString())
				.isEqualTo("#/components/schemas/ProblemDetail");
		}
		assertThat(fieldNames(written.at("/components/schemas/ProductList/properties"))).containsExactlyInAnyOrder("items",
				"page", "page_size", "has_next");
		assertThat(fieldNames(written.at("/components/schemas/ProductRow/properties"))).containsExactlyInAnyOrder("id", "name",
				"slug", "base_price", "is_visible", "image_id", "variant_count", "stock_total");
		assertThat(fieldNames(written.at("/components/schemas/ProductDetail/properties"))).containsExactlyInAnyOrder("id",
				"name", "slug", "description", "base_price", "is_visible", "category_ids", "categories", "options", "variants",
				"images");
		assertThat(written.at("/components/schemas/ProductDetail/properties/categories/items/$ref").asString())
			.isEqualTo("#/components/schemas/CategoryItem");
		assertThat(fieldNames(written.at("/components/schemas/VariantItem/properties"))).containsExactlyInAnyOrder("id",
				"option_values", "sku", "barcode", "price_delta", "stock", "is_visible", "in_options");
		assertThat(fieldNames(written.at("/components/schemas/ImageItem/properties"))).containsExactlyInAnyOrder("id", "width",
				"height");
		assertThat(fieldNames(written.at("/components/schemas/OptionGroup/properties"))).containsExactlyInAnyOrder("name",
				"values");
		// 상품 만들기·고치기·지우기(3-A2 스펙 3절). 만들기 본문에는 is_visible 이 없다(새 상품은 숨김, R-8). 금액 칸은 정수 꼴
		JsonNode createProduct = written.at("/paths/~1api~1admin~1shop~1products/post/responses");
		assertThat(fieldNames(createProduct)).containsExactlyInAnyOrder("201", "400", "401", "403", "409", "422", "429");
		assertThat(createProduct.at("/201/content/*~1*/schema/$ref").asString()).isEqualTo("#/components/schemas/Created");
		JsonNode updateProduct = written.at("/paths/~1api~1admin~1shop~1products~1{id}/post/responses");
		assertThat(fieldNames(updateProduct)).containsExactlyInAnyOrder("204", "400", "401", "403", "404", "409", "422", "429");
		JsonNode deleteProduct = written.at("/paths/~1api~1admin~1shop~1products~1{id}~1delete/post/responses");
		// 주문된 상품은 409(3-C 스펙 C-4)
		assertThat(fieldNames(deleteProduct)).containsExactlyInAnyOrder("204", "401", "403", "404", "409", "429");
		for (JsonNode r : java.util.List.of(updateProduct, deleteProduct)) {
			assertThat(r.at("/204/content").isMissingNode()).isTrue();
		}
		for (JsonNode r : java.util.List.of(createProduct.get("409"), createProduct.get("422"), updateProduct.get("404"),
				updateProduct.get("409"), updateProduct.get("422"), deleteProduct.get("404"), deleteProduct.get("409"))) {
			assertThat(r.at("/content/application~1problem+json/schema/$ref").asString())
				.isEqualTo("#/components/schemas/ProblemDetail");
		}
		assertThat(fieldNames(written.at("/components/schemas/ProductInput/properties"))).containsExactlyInAnyOrder("name",
				"slug", "description", "base_price", "category_ids");
		assertThat(written.at("/components/schemas/ProductInput/properties/base_price/type").asString()).isEqualTo("integer");
		assertThat(fieldNames(written.at("/components/schemas/ProductUpdate/properties"))).containsExactlyInAnyOrder("name",
				"slug", "description", "base_price", "is_visible", "category_ids");
		assertThat(written.at("/components/schemas/ProductUpdate/properties/base_price/type").asString()).isEqualTo("integer");
		// 옵션 저장·조합 저장(3-A2 스펙 3절). 조합 행에는 절대값 stock 칸이 없다 — 실리면 422 로 거절하는 숨긴 칸이다(A2-3)
		JsonNode saveOptions = written.at("/paths/~1api~1admin~1shop~1products~1{id}~1options/post/responses");
		assertThat(fieldNames(saveOptions)).containsExactlyInAnyOrder("204", "400", "401", "403", "404", "422", "429");
		JsonNode saveVariants = written.at("/paths/~1api~1admin~1shop~1products~1{id}~1variants/post/responses");
		assertThat(fieldNames(saveVariants)).containsExactlyInAnyOrder("204", "400", "401", "403", "404", "409", "422", "429");
		for (JsonNode r : java.util.List.of(saveOptions, saveVariants)) {
			assertThat(r.at("/204/content").isMissingNode()).isTrue();
		}
		for (JsonNode r : java.util.List.of(saveOptions.get("404"), saveOptions.get("422"), saveVariants.get("404"),
				saveVariants.get("409"), saveVariants.get("422"))) {
			assertThat(r.at("/content/application~1problem+json/schema/$ref").asString())
				.isEqualTo("#/components/schemas/ProblemDetail");
		}
		assertThat(fieldNames(written.at("/components/schemas/OptionsInput/properties"))).containsExactly("options");
		assertThat(written.at("/components/schemas/OptionsInput/properties/options/items/$ref").asString())
			.isEqualTo("#/components/schemas/OptionGroup");
		assertThat(fieldNames(written.at("/components/schemas/VariantsInput/properties"))).containsExactly("variants");
		assertThat(fieldNames(written.at("/components/schemas/VariantEdit/properties"))).containsExactlyInAnyOrder("id", "sku",
				"barcode", "price_delta", "stock_delta", "hidden");
		for (String money : java.util.List.of("price_delta", "stock_delta")) {
			assertThat(written.at("/components/schemas/VariantEdit/properties/" + money + "/type").asString()).as(money)
				.isEqualTo("integer");
		}
		// A-513 QR 라벨(3-I 스펙 PI-3). 서버는 좌표(size·path), <svg> 는 화면. SKU 가 없으면 null
		JsonNode labels = written.at("/paths/~1api~1admin~1shop~1products~1{id}~1labels/get/responses");
		assertThat(fieldNames(labels)).containsExactlyInAnyOrder("200", "401", "403", "404", "429");
		assertThat(labels.at("/200/content/*~1*/schema/$ref").asString()).isEqualTo("#/components/schemas/LabelSheet");
		for (String code : java.util.List.of("401", "403", "404", "429")) {
			assertThat(labels.at("/" + code + "/content/application~1problem+json/schema/$ref").asString())
				.as(code).isEqualTo("#/components/schemas/ProblemDetail");
		}
		assertThat(fieldNames(written.at("/components/schemas/LabelSheet/properties"))).containsExactlyInAnyOrder("product_name",
				"labels");
		assertThat(written.at("/components/schemas/LabelSheet/properties/labels/items/$ref").asString())
			.isEqualTo("#/components/schemas/Label");
		assertThat(fieldNames(written.at("/components/schemas/Label/properties"))).containsExactlyInAnyOrder("variant_id",
				"option_label", "sku", "size", "path");
		assertThat(written.at("/components/schemas/Label/properties/size/type").asString()).isEqualTo("integer");
		assertThat(written.at("/components/schemas/Label/properties/sku/type").toString()).isEqualTo("[\"string\",\"null\"]");
		// A-517 재고 목록·A-514 입고·A-515 조사(3-I 스펙 2절). 수량 칸은 integer, 조사 409 는 재고를 싣지 않는 Problem Details
		JsonNode stockList = written.at("/paths/~1api~1admin~1shop~1stock/get/responses");
		assertThat(fieldNames(stockList)).containsExactlyInAnyOrder("200", "400", "401", "403", "422", "429");
		assertThat(stockList.at("/200/content/*~1*/schema/$ref").asString()).isEqualTo("#/components/schemas/StockList");
		JsonNode receive = written.at("/paths/~1api~1admin~1shop~1stock~1receive/post/responses");
		assertThat(fieldNames(receive)).containsExactlyInAnyOrder("200", "400", "401", "403", "404", "422", "429");
		JsonNode count = written.at("/paths/~1api~1admin~1shop~1stock~1count/post/responses");
		assertThat(fieldNames(count)).containsExactlyInAnyOrder("200", "400", "401", "403", "404", "409", "422", "429");
		for (JsonNode r : java.util.List.of(receive, count)) {
			assertThat(r.at("/200/content/*~1*/schema/$ref").asString()).isEqualTo("#/components/schemas/StockResult");
		}
		for (JsonNode r : java.util.List.of(stockList.get("400"), stockList.get("422"), receive.get("404"), receive.get("422"),
				count.get("404"), count.get("409"), count.get("422"))) {
			assertThat(r.at("/content/application~1problem+json/schema/$ref").asString())
				.isEqualTo("#/components/schemas/ProblemDetail");
		}
		assertThat(fieldNames(written.at("/components/schemas/StockList/properties"))).containsExactlyInAnyOrder("items", "page",
				"page_size", "has_next", "exact");
		assertThat(written.at("/components/schemas/StockList/properties/items/items/$ref").asString())
			.isEqualTo("#/components/schemas/StockRow");
		assertThat(fieldNames(written.at("/components/schemas/StockRow/properties"))).containsExactlyInAnyOrder("variant_id",
				"product_id", "product_name", "option_label", "sku", "barcode", "stock", "outbound", "visible");
		for (String code : java.util.List.of("sku", "barcode")) {
			assertThat(written.at("/components/schemas/StockRow/properties/" + code + "/type").toString()).as(code)
				.isEqualTo("[\"string\",\"null\"]");
		}
		assertThat(fieldNames(written.at("/components/schemas/ReceiveInput/properties"))).containsExactlyInAnyOrder("variant_id",
				"quantity");
		assertThat(written.at("/components/schemas/ReceiveInput/properties/quantity/type").asString()).isEqualTo("integer");
		assertThat(fieldNames(written.at("/components/schemas/CountInput/properties"))).containsExactlyInAnyOrder("variant_id",
				"counted", "ledger", "memo");
		for (String n : java.util.List.of("counted", "ledger")) {
			assertThat(written.at("/components/schemas/CountInput/properties/" + n + "/type").asString()).as(n).isEqualTo("integer");
		}
		assertThat(written.at("/components/schemas/CountInput/properties/memo/type").toString()).isEqualTo("[\"string\",\"null\"]");
		assertThat(fieldNames(written.at("/components/schemas/StockResult/properties"))).containsExactly("stock");
		// A-516 피킹 대조(3-I 스펙 PI-8). 서버는 행을 바꾸지 않는다. 수량 칸(맵 값 포함)은 integer
		JsonNode pickList = written.at("/paths/~1api~1admin~1shop~1orders~1{orderNo}~1pick/get/responses");
		assertThat(fieldNames(pickList)).containsExactlyInAnyOrder("200", "401", "403", "404", "409", "429");
		assertThat(pickList.at("/200/content/*~1*/schema/$ref").asString()).isEqualTo("#/components/schemas/PickList");
		JsonNode pickScan = written.at("/paths/~1api~1admin~1shop~1orders~1{orderNo}~1pick/post/responses");
		assertThat(fieldNames(pickScan)).containsExactlyInAnyOrder("200", "400", "401", "403", "404", "409", "422", "429");
		assertThat(pickScan.at("/200/content/*~1*/schema/$ref").asString()).isEqualTo("#/components/schemas/PickResult");
		for (JsonNode r : java.util.List.of(pickList.get("404"), pickList.get("409"), pickScan.get("404"), pickScan.get("409"),
				pickScan.get("422"))) {
			assertThat(r.at("/content/application~1problem+json/schema/$ref").asString())
				.isEqualTo("#/components/schemas/ProblemDetail");
		}
		assertThat(fieldNames(written.at("/components/schemas/PickList/properties"))).containsExactly("lines");
		assertThat(written.at("/components/schemas/PickList/properties/lines/items/$ref").asString())
			.isEqualTo("#/components/schemas/PickLine");
		assertThat(fieldNames(written.at("/components/schemas/PickLine/properties"))).containsExactlyInAnyOrder("variant_id",
				"product_name", "option_label", "quantity");
		assertThat(written.at("/components/schemas/PickLine/properties/quantity/type").asString()).isEqualTo("integer");
		assertThat(fieldNames(written.at("/components/schemas/PickInput/properties"))).containsExactlyInAnyOrder("code", "quantity",
				"counted");
		assertThat(written.at("/components/schemas/PickInput/properties/quantity/type").toString()).isEqualTo("[\"integer\",\"null\"]");
		assertThat(written.at("/components/schemas/PickInput/properties/counted/additionalProperties/type").asString()).isEqualTo("integer");
		assertThat(fieldNames(written.at("/components/schemas/PickResult/properties"))).containsExactlyInAnyOrder("counted", "complete");
		assertThat(written.at("/components/schemas/PickResult/properties/counted/additionalProperties/type").asString()).isEqualTo("integer");
		// 상품 사진(3-A2 스펙 3절). 올리기는 A-310 꼴(몸통이 파일 바이트, 두 미디어 형, consumes 없음), 201 은 Created
		JsonNode productImage = written.at("/paths/~1api~1admin~1shop~1products~1{id}~1images/post");
		assertThat(fieldNames(productImage.at("/requestBody/content"))).containsExactlyInAnyOrder("image/jpeg", "image/png");
		assertThat(productImage.at("/requestBody/required").asBoolean()).isTrue();
		for (String type : java.util.List.of("image~1jpeg", "image~1png")) {
			assertThat(productImage.at("/requestBody/content/" + type + "/schema/format").asString()).as(type).isEqualTo("binary");
		}
		JsonNode productImageResponses = productImage.get("responses");
		assertThat(fieldNames(productImageResponses)).containsExactlyInAnyOrder("201", "401", "403", "404", "408", "409", "413", "415",
				"422", "429", "503");
		assertThat(productImageResponses.at("/201/content/*~1*/schema/$ref").asString()).isEqualTo("#/components/schemas/Created");
		for (String code : java.util.List.of("401", "403", "404", "408", "409", "413", "415", "422", "429", "503")) {
			assertThat(productImageResponses.at("/" + code + "/content/application~1problem+json/schema/$ref").asString())
				.as(code).isEqualTo("#/components/schemas/ProblemDetail");
		}
		JsonNode deleteImage = written.at("/paths/~1api~1admin~1shop~1images~1{id}~1delete/post/responses");
		assertThat(fieldNames(deleteImage)).containsExactlyInAnyOrder("204", "401", "403", "404", "429");
		assertThat(deleteImage.at("/204/content").isMissingNode()).isTrue();
		// 관리 썸네일은 관리자 한도에서 빠진다 — 429 가 없다(A2-14). 공개 둘은 /api/media 와 같은 200·404
		java.util.Map<String, java.util.List<String>> serving = java.util.Map.of("~1api~1admin~1shop~1images~1{id}~1thumb",
				java.util.List.of("200", "401", "403", "404"), "~1api~1shop~1images~1{id}", java.util.List.of("200", "404"),
				"~1api~1shop~1images~1{id}~1thumb", java.util.List.of("200", "404"));
		serving.forEach((path, codes) -> {
			JsonNode serve = written.at("/paths/" + path + "/get/responses");
			assertThat(fieldNames(serve)).as(path).containsExactlyInAnyOrderElementsOf(codes);
			assertThat(fieldNames(serve.at("/200/content"))).as(path).containsExactlyInAnyOrder("image/jpeg", "image/png");
			assertThat(serve.at("/404/content/application~1problem+json/schema/$ref").asString()).as(path)
				.isEqualTo("#/components/schemas/ProblemDetail");
		});
		// 공개 상품 목록·상세·카테고리(3-B 스펙 3절). 카테고리는 관리 목록과 같은 CategoryItem 의 배열
		JsonNode shopList = written.at("/paths/~1api~1shop~1products/get/responses");
		assertThat(fieldNames(shopList)).containsExactlyInAnyOrder("200", "404", "422", "429");
		JsonNode shopDetail = written.at("/paths/~1api~1shop~1products~1{slug}/get/responses");
		assertThat(fieldNames(shopDetail)).containsExactlyInAnyOrder("200", "404");
		JsonNode shopCategories = written.at("/paths/~1api~1shop~1categories/get/responses");
		assertThat(fieldNames(shopCategories)).containsExactly("200");
		assertThat(shopCategories.at("/200/content/*~1*/schema/items/$ref").asString())
			.isEqualTo("#/components/schemas/CategoryItem");
		for (JsonNode r : java.util.List.of(shopList.get("404"), shopList.get("422"), shopDetail.get("404"))) {
			assertThat(r.at("/content/application~1problem+json/schema/$ref").asString())
				.isEqualTo("#/components/schemas/ProblemDetail");
		}
		assertThat(fieldNames(written.at("/components/schemas/ProductPage/properties"))).containsExactlyInAnyOrder("items",
				"page", "has_next", "category");
		assertThat(fieldNames(written.at("/components/schemas/ProductCard/properties"))).containsExactlyInAnyOrder("id", "slug",
				"name", "price", "price_varies", "sold_out", "image_id");
		assertThat(fieldNames(written.at("/components/schemas/CategoryRef/properties"))).containsExactlyInAnyOrder("id", "name",
				"slug");
		assertThat(fieldNames(written.at("/components/schemas/ProductView/properties"))).containsExactlyInAnyOrder("id", "slug",
				"name", "description", "options", "variants", "images");
		assertThat(fieldNames(written.at("/components/schemas/VariantView/properties"))).containsExactlyInAnyOrder("id",
				"option_values", "price", "stock");
		// 장바구니 보기·담기(3-B 스펙 3절). 담기 본문은 받을 칸 둘뿐이고 수량은 정수 꼴, 줄 status 는 셋
		assertThat(fieldNames(written.at("/paths/~1api~1shop~1cart/get/responses"))).containsExactly("200");
		JsonNode addItem = written.at("/paths/~1api~1shop~1cart~1items/post/responses");
		assertThat(fieldNames(addItem)).containsExactlyInAnyOrder("204", "400", "403", "404", "422", "429");
		assertThat(addItem.at("/204/content").isMissingNode()).isTrue();
		for (String code : java.util.List.of("400", "403", "404", "422", "429")) {
			assertThat(addItem.at("/" + code + "/content/application~1problem+json/schema/$ref").asString()).as(code)
				.isEqualTo("#/components/schemas/ProblemDetail");
		}
		assertThat(fieldNames(written.at("/components/schemas/AddInput/properties"))).containsExactlyInAnyOrder("variant_id",
				"quantity");
		assertThat(written.at("/components/schemas/AddInput/properties/quantity/type").asString()).isEqualTo("integer");
		assertThat(fieldNames(written.at("/components/schemas/CartView/properties"))).containsExactlyInAnyOrder("items", "total",
				"over_limit");
		assertThat(fieldNames(written.at("/components/schemas/CartLine/properties"))).containsExactlyInAnyOrder("id",
				"variant_id", "product_name", "product_slug", "image_id", "option_label", "quantity", "status", "unit_price",
				"stock", "line_amount");
		assertThat(written.at("/components/schemas/CartLine/properties/status/enum").toString())
			.isEqualTo("[\"ok\",\"short\",\"unavailable\"]");
		// 장바구니 수량·빼기·비우기(3-B 스펙 3절). 수량 본문은 quantity 하나(정수 꼴)
		java.util.Map<String, java.util.List<String>> cartWrites = java.util.Map.of("~1api~1shop~1cart~1items~1{id}",
				java.util.List.of("204", "400", "403", "404", "422"), "~1api~1shop~1cart~1items~1{id}~1delete",
				java.util.List.of("204", "403", "404"), "~1api~1shop~1cart~1clear", java.util.List.of("204", "403"));
		cartWrites.forEach((path, codes) -> {
			JsonNode r = written.at("/paths/" + path + "/post/responses");
			assertThat(fieldNames(r)).as(path).containsExactlyInAnyOrderElementsOf(codes);
			assertThat(r.at("/204/content").isMissingNode()).as(path).isTrue();
			for (String code : codes.subList(1, codes.size())) {
				assertThat(r.at("/" + code + "/content/application~1problem+json/schema/$ref").asString()).as(path + " " + code)
					.isEqualTo("#/components/schemas/ProblemDetail");
			}
		});
		assertThat(fieldNames(written.at("/components/schemas/QuantityInput/properties"))).containsExactly("quantity");
		assertThat(written.at("/components/schemas/QuantityInput/properties/quantity/type").asString()).isEqualTo("integer");
		// 주문서 P-405(3-C 스펙 3절). 줄은 장바구니와 같은 CartLine, 약관은 시행 중 한 행씩
		assertThat(fieldNames(written.at("/paths/~1api~1shop~1checkout/get/responses"))).containsExactlyInAnyOrder("200", "503");
		assertThat(written.at("/paths/~1api~1shop~1checkout/get/responses/503/content/application~1problem+json/schema/$ref").asString())
			.isEqualTo("#/components/schemas/ProblemDetail");
		assertThat(written.at("/paths/~1api~1shop~1checkout/get/responses/200/content/*~1*/schema/$ref").asString())
			.isEqualTo("#/components/schemas/CheckoutView");
		assertThat(fieldNames(written.at("/components/schemas/CheckoutView/properties"))).containsExactlyInAnyOrder("items",
				"subtotal_amount", "shipping_fee", "total_amount", "over_limit", "terms");
		assertThat(written.at("/components/schemas/CheckoutView/properties/items/items/$ref").asString())
			.isEqualTo("#/components/schemas/CartLine");
		assertThat(written.at("/components/schemas/CheckoutView/properties/terms/items/$ref").asString())
			.isEqualTo("#/components/schemas/TermsChoice");
		assertThat(fieldNames(written.at("/components/schemas/TermsChoice/properties"))).containsExactlyInAnyOrder("id", "kind",
				"version", "is_required");
		// 주문 생성 P-406(3-C 스펙 3절). 받는 칸은 아홉이고 금액 칸이 없다. 응답은 번호와 금액뿐이다(개인정보 없음)
		JsonNode orders = written.at("/paths/~1api~1shop~1orders/post/responses");
		assertThat(fieldNames(orders)).containsExactlyInAnyOrder("201", "400", "403", "409", "422", "429", "503");
		assertThat(orders.at("/201/content/*~1*/schema/$ref").asString()).isEqualTo("#/components/schemas/OrderCreated");
		// 합계 0원 주문은 422(3-D R-4)
		assertThat(orders.at("/422/description").asString()).contains("0원");
		for (String code : java.util.List.of("400", "403", "409", "422", "429", "503")) {
			assertThat(orders.at("/" + code + "/content/application~1problem+json/schema/$ref").asString()).as(code)
				.isEqualTo("#/components/schemas/ProblemDetail");
		}
		assertThat(written.at("/paths/~1api~1shop~1orders/post/requestBody/content/application~1json/schema/$ref").asString())
			.isEqualTo("#/components/schemas/OrderInput");
		assertThat(fieldNames(written.at("/components/schemas/OrderInput/properties"))).containsExactlyInAnyOrder("orderer_email",
				"orderer_phone", "receiver_name", "receiver_phone", "postcode", "address1", "address2", "delivery_memo",
				"agreed_terms");
		assertThat(fieldNames(written.at("/components/schemas/OrderCreated/properties"))).containsExactlyInAnyOrder("id",
				"order_no", "subtotal_amount", "discount_amount", "shipping_fee", "total_amount");
		// 약관 A-207·P-411, 정책 A-512(3-C 스펙 3절). 약관은 추가만이고 목록은 폐기 시각을 싣는다. 정책 금액은 정수 꼴
		java.util.Map<String, java.util.List<String>> termsPolicy = java.util.Map.of("~1api~1shop~1terms~1{id}/get",
				java.util.List.of("200", "404"), "~1api~1admin~1shop~1terms/get", java.util.List.of("200", "401", "403", "429"),
				"~1api~1admin~1shop~1terms/post", java.util.List.of("201", "400", "401", "403", "409", "422", "429"),
				"~1api~1admin~1shop~1policy/get", java.util.List.of("200", "401", "403", "429"), "~1api~1admin~1shop~1policy/post",
				java.util.List.of("204", "400", "401", "403", "422", "429"));
		termsPolicy.forEach((path, codes) -> {
			JsonNode r = written.at("/paths/" + path + "/responses");
			assertThat(fieldNames(r)).as(path).containsExactlyInAnyOrderElementsOf(codes);
			for (String code : codes.subList(1, codes.size())) {
				assertThat(r.at("/" + code + "/content/application~1problem+json/schema/$ref").asString()).as(path + " " + code)
					.isEqualTo("#/components/schemas/ProblemDetail");
			}
		});
		assertThat(written.at("/paths/~1api~1admin~1shop~1policy/post/responses/204/content").isMissingNode()).isTrue();
		// A-209 결제 설정(3-D 스펙 3절). 시크릿은 secret_key_set 뿐이고, 연결 확인은 본문이 없다. 새 스키마·경로에 example 이 없다(키 모양 값이 문서에 실리지 않게)
		java.util.Map<String, java.util.List<String>> payment = java.util.Map.of("~1api~1admin~1shop~1payment/get",
				java.util.List.of("200", "401", "403", "429"), "~1api~1admin~1shop~1payment/post",
				java.util.List.of("204", "400", "401", "403", "422", "429"), "~1api~1admin~1shop~1payment~1verify/post",
				java.util.List.of("200", "401", "403", "409", "429"));
		payment.forEach((path, codes) -> {
			JsonNode r = written.at("/paths/" + path + "/responses");
			assertThat(fieldNames(r)).as(path).containsExactlyInAnyOrderElementsOf(codes);
			for (String code : codes.subList(1, codes.size())) {
				assertThat(r.at("/" + code + "/content/application~1problem+json/schema/$ref").asString()).as(path + " " + code)
					.isEqualTo("#/components/schemas/ProblemDetail");
			}
			assertThat(written.at("/paths/" + path).toString()).as(path).doesNotContain("\"example");
		});
		assertThat(written.at("/paths/~1api~1admin~1shop~1payment/post/responses/204/content").isMissingNode()).isTrue();
		assertThat(written.at("/paths/~1api~1admin~1shop~1payment/get/responses/200/content/*~1*/schema/$ref").asString())
			.isEqualTo("#/components/schemas/PaymentView");
		assertThat(written.at("/paths/~1api~1admin~1shop~1payment/post/requestBody/content/application~1json/schema/$ref").asString())
			.isEqualTo("#/components/schemas/PaymentInput");
		assertThat(written.at("/paths/~1api~1admin~1shop~1payment~1verify/post/requestBody").isMissingNode()).isTrue();
		assertThat(written.at("/paths/~1api~1admin~1shop~1payment~1verify/post/responses/200/content/*~1*/schema/$ref").asString())
			.isEqualTo("#/components/schemas/VerifyResult");
		assertThat(fieldNames(written.at("/components/schemas/PaymentView/properties"))).containsExactlyInAnyOrder("provider",
				"client_key", "secret_key_set", "mode", "state", "can_manage", "webhook_key_set");
		assertThat(written.at("/components/schemas/PaymentView/properties/mode/type").toString()).contains("null");
		assertThat(fieldNames(written.at("/components/schemas/PaymentInput/properties"))).containsExactlyInAnyOrder("provider",
				"client_key", "secret_key", "webhook_key");
		// 3-E PE-3: 웹훅 보안 키 칸(값은 다시 내보내지 않는다 — webhook_key_set 뿐)
		assertThat(written.at("/paths/~1api~1admin~1shop~1payment/post/responses/422/description").asString())
			.contains("errors.webhook_key");
		assertThat(fieldNames(written.at("/components/schemas/VerifyResult/properties"))).containsExactly("result");
		for (String schema : java.util.List.of("PaymentView", "PaymentInput", "VerifyResult")) {
			assertThat(written.at("/components/schemas/" + schema).toString()).as(schema).doesNotContain("\"example");
		}
		// 결제 목록 A-508·반영·웹훅 이력 A-603(3-E 스펙 3절, 계획 해석 10). 반영은 본문이 없다. 새 스키마·경로에 example 이 없다
		java.util.Map<String, java.util.List<String>> reconcile = java.util.Map.of("~1api~1admin~1shop~1payments/get",
				java.util.List.of("200", "401", "403", "422", "429"), "~1api~1admin~1shop~1payments~1{paymentId}~1resolve/post",
				java.util.List.of("200", "401", "403", "404", "409", "429", "500", "502", "503"), "~1api~1admin~1shop~1webhooks/get",
				java.util.List.of("200", "401", "403", "422", "429"));
		reconcile.forEach((path, codes) -> {
			JsonNode r = written.at("/paths/" + path + "/responses");
			assertThat(fieldNames(r)).as(path).containsExactlyInAnyOrderElementsOf(codes);
			for (String code : codes.subList(1, codes.size())) {
				assertThat(r.at("/" + code + "/content/application~1problem+json/schema/$ref").asString()).as(path + " " + code)
					.isEqualTo("#/components/schemas/ProblemDetail");
			}
			assertThat(written.at("/paths/" + path).toString()).as(path).doesNotContain("\"example");
		});
		java.util.Map.of("~1api~1admin~1shop~1payments/get", "PaymentList", "~1api~1admin~1shop~1payments~1{paymentId}~1resolve/post",
				"ResolveResult", "~1api~1admin~1shop~1webhooks/get", "WebhookList").forEach((path, schema) -> assertThat(
						written.at("/paths/" + path + "/responses/200/content/*~1*/schema/$ref").asString()).as(path)
					.isEqualTo("#/components/schemas/" + schema));
		assertThat(written.at("/paths/~1api~1admin~1shop~1payments~1{paymentId}~1resolve/post/requestBody").isMissingNode()).isTrue();
		assertThat(fieldNames(written.at("/components/schemas/PaymentList/properties"))).containsExactlyInAnyOrder("from", "to", "page",
				"has_next", "items");
		assertThat(fieldNames(written.at("/components/schemas/PaymentRow/properties"))).containsExactlyInAnyOrder("payment_id",
				"order_no", "kind", "created_at", "status", "order_status", "amount", "key_head", "recorded_status", "pg_status",
				"pg_amount", "diff", "resolvable", "webhook_failed");
		for (String nullable : java.util.List.of("recorded_status", "pg_status", "pg_amount")) {
			assertThat(written.at("/components/schemas/PaymentRow/properties/" + nullable + "/type").toString()).as(nullable).contains("null");
		}
		assertThat(fieldNames(written.at("/components/schemas/ResolveResult/properties"))).containsExactly("result");
		assertThat(fieldNames(written.at("/components/schemas/WebhookList/properties"))).containsExactlyInAnyOrder("page", "has_next",
				"items", "from", "to");
		assertThat(fieldNames(written.at("/components/schemas/WebhookRow/properties"))).containsExactlyInAnyOrder("id", "pg",
				"event_type", "order_no", "status", "outcome", "created_at", "payload_head", "payload_cut");
		assertThat(written.at("/components/schemas/WebhookRow/properties/outcome/type").toString()).contains("null");
		for (String schema : java.util.List.of("PaymentList", "PaymentRow", "ResolveResult", "WebhookList", "WebhookRow")) {
			assertThat(written.at("/components/schemas/" + schema).toString()).as(schema).doesNotContain("\"example");
		}
		// 관리 주문 목록 A-504·상세 A-505(3-F 스펙 3절). 새 스키마·경로에 example 이 없다
		java.util.Map<String, java.util.List<String>> adminOrders = java.util.Map.of("~1api~1admin~1shop~1orders/get",
				java.util.List.of("200", "401", "403", "422", "429"), "~1api~1admin~1shop~1orders~1{orderNo}/get",
				java.util.List.of("200", "401", "403", "404", "429"));
		adminOrders.forEach((path, codes) -> {
			JsonNode r = written.at("/paths/" + path + "/responses");
			assertThat(fieldNames(r)).as(path).containsExactlyInAnyOrderElementsOf(codes);
			for (String code : codes.subList(1, codes.size())) {
				assertThat(r.at("/" + code + "/content/application~1problem+json/schema/$ref").asString()).as(path + " " + code)
					.isEqualTo("#/components/schemas/ProblemDetail");
			}
			assertThat(written.at("/paths/" + path).toString()).as(path).doesNotContain("\"example");
		});
		java.util.Map.of("~1api~1admin~1shop~1orders/get", "AdminOrderList", "~1api~1admin~1shop~1orders~1{orderNo}/get", "AdminOrder")
			.forEach((path, schema) -> assertThat(written.at("/paths/" + path + "/responses/200/content/*~1*/schema/$ref").asString())
				.as(path).isEqualTo("#/components/schemas/" + schema));
		assertThat(fieldNames(written.at("/components/schemas/AdminOrderList/properties"))).containsExactlyInAnyOrder("from", "to", "status", "page",
				"has_next", "items");
		assertThat(fieldNames(written.at("/components/schemas/AdminOrderRow/properties"))).containsExactlyInAnyOrder("order_no",
				"status", "created_at", "total_amount", "receiver_name", "member", "first_item_name", "item_count", "open_refund");
		assertThat(fieldNames(written.at("/components/schemas/AdminOrder/properties"))).containsExactlyInAnyOrder("order_no", "status",
				"created_at", "updated_at", "delivered_at", "member", "subtotal_amount", "discount_amount", "shipping_fee", "total_amount",
				"orderer_email", "orderer_phone", "receiver_name", "receiver_phone", "postcode", "address1", "address2", "delivery_memo",
				"items", "payments", "shipments", "carriers", "refunds", "returns", "return_fee");
		// 반품 내역(3-H PH-17) — 손님·관리가 같은 레코드, 관리에는 지금의 반품 배송비 정책(수거 확인 대화용)
		assertThat(written.at("/components/schemas/AdminOrder/properties/returns/items/$ref").asString())
			.isEqualTo("#/components/schemas/ReturnView");
		assertThat(written.at("/components/schemas/AdminOrder/properties/return_fee/$ref").asString()).isEqualTo("#/components/schemas/ReturnFee");
		assertThat(fieldNames(written.at("/components/schemas/ReturnFee/properties"))).containsExactlyInAnyOrder("policy", "amount");
		assertThat(fieldNames(written.at("/components/schemas/ReturnView/properties"))).containsExactlyInAnyOrder("id", "status", "reason",
				"reject_reason", "fault", "fee_policy", "fee_amount", "refund_amount", "refund_id", "created_at", "items", "kind",
				"new_option_label", "price_difference", "diff_payment", "unpaid_days");
		for (String nullable : java.util.List.of("reject_reason", "fault", "fee_policy", "fee_amount", "refund_amount", "refund_id",
				"new_option_label", "price_difference", "unpaid_days")) {
			assertThat(written.at("/components/schemas/ReturnView/properties/" + nullable + "/type").toString()).as(nullable).contains("null");
		}
		// 3-H2b 차액 결제 상태(Minor 5·해석 4) — 없으면 null
		assertThat(written.at("/components/schemas/ReturnView/properties/diff_payment/oneOf/0/$ref").asString())
			.isEqualTo("#/components/schemas/DiffPayment");
		assertThat(written.at("/components/schemas/ReturnView/properties/diff_payment/oneOf/1/type").asString()).isEqualTo("null");
		assertThat(fieldNames(written.at("/components/schemas/DiffPayment/properties"))).containsExactlyInAnyOrder("status", "amount");
		assertThat(written.at("/components/schemas/ReturnView/properties/items/items/$ref").asString())
			.isEqualTo("#/components/schemas/ReturnItemView");
		assertThat(fieldNames(written.at("/components/schemas/ReturnItemView/properties"))).containsExactlyInAnyOrder("product_name",
				"option_label", "quantity", "exchanged_quantity", "exchanged_option_label");
		for (String schema : java.util.List.of("ReturnView", "ReturnItemView", "ReturnFee")) {
			assertThat(written.at("/components/schemas/" + schema).toString()).as(schema).doesNotContain("\"example");
		}
		assertThat(fieldNames(written.at("/components/schemas/AdminOrderPayment/properties"))).containsExactlyInAnyOrder("kind",
				"status", "amount", "key_head", "approved_at", "created_at");
		assertThat(fieldNames(written.at("/components/schemas/CarrierOption/properties"))).containsExactlyInAnyOrder("code", "name");
		assertThat(fieldNames(written.at("/components/schemas/OrderLine/properties"))).containsExactlyInAnyOrder("id", "product_name",
				"option_label", "unit_price", "quantity", "line_amount", "discount_amount", "settled_quantity", "exchanged_left",
				"exchanged_option_label");
		// 3-H3 SP-10: 교환이 없으면 글자는 null
		for (String nullable : java.util.List.of("ReturnItemView", "OrderLine")) {
			assertThat(written.at("/components/schemas/" + nullable + "/properties/exchanged_option_label/type").toString()).as(nullable)
				.contains("null");
		}
		// 취소·환불 내역(3-G PG-25·해석 6) — 손님 칸 열하나, 관리는 시도·PG 코드·시각 셋을 더한다. PG 원문은 어느 쪽에도 없다
		assertThat(fieldNames(written.at("/components/schemas/RefundView/properties"))).containsExactlyInAnyOrder("id", "kind", "status",
				"done_via", "requester", "amount", "reason", "reject_reason", "created_at", "done_at", "items");
		assertThat(fieldNames(written.at("/components/schemas/AdminRefundView/properties"))).containsExactlyInAnyOrder("id", "kind",
				"status", "done_via", "requester", "amount", "reason", "reject_reason", "created_at", "done_at", "items", "attempt", "pg_code",
				"sent_at", "recheck_until", "retry_after");
		assertThat(fieldNames(written.at("/components/schemas/RefundItemView/properties"))).containsExactlyInAnyOrder("product_name",
				"option_label", "quantity", "amount");
		for (String nullable : java.util.List.of("RefundView/properties/done_via", "RefundView/properties/reject_reason",
				"RefundView/properties/done_at", "AdminRefundView/properties/done_via", "AdminRefundView/properties/reject_reason",
				"AdminRefundView/properties/done_at", "AdminRefundView/properties/pg_code", "AdminRefundView/properties/sent_at",
				"AdminRefundView/properties/recheck_until", "AdminRefundView/properties/retry_after")) {
			assertThat(written.at("/components/schemas/" + nullable + "/type").toString()).as(nullable).contains("null");
		}
		assertThat(fieldNames(written.at("/components/schemas/ShipmentInfo/properties"))).containsExactlyInAnyOrder("carrier",
				"carrier_name", "tracking_no", "tracking_url", "shipped_at", "kind", "return_id");
		// 기간 조회(3-F 스펙 PF-18) — A-504·A-601·A-603 은 받은 기간을 되싣는다(없으면 null)
		assertThat(fieldNames(written.at("/components/schemas/OplogPage/properties"))).containsExactlyInAnyOrder("items", "page",
				"page_size", "total", "from", "to");
		for (String path : java.util.List.of("~1api~1admin~1shop~1orders/get", "~1api~1admin~1oplog/get", "~1api~1admin~1shop~1webhooks/get")) {
			assertThat(written.at("/paths/" + path + "/responses/422/description").asString()).as(path).contains("errors.from", "errors.to");
		}
		for (String nullable : java.util.List.of("AdminOrderList/properties/from", "AdminOrderList/properties/to",
				"OplogPage/properties/from", "OplogPage/properties/to", "WebhookList/properties/from", "WebhookList/properties/to",
				"AdminOrderList/properties/status", "AdminOrder/properties/delivered_at",
				"AdminOrderPayment/properties/approved_at", "ShipmentInfo/properties/tracking_url", "ShipmentInfo/properties/return_id")) {
			assertThat(written.at("/components/schemas/" + nullable + "/type").toString()).as(nullable).contains("null");
		}
		for (String schema : java.util.List.of("AdminOrderList", "AdminOrderRow", "AdminOrder", "AdminOrderPayment", "CarrierOption",
				"OrderLine", "ShipmentInfo", "RefundView", "AdminRefundView", "RefundItemView")) {
			assertThat(written.at("/components/schemas/" + schema).toString()).as(schema).doesNotContain("\"example");
		}
		// 주문 전이 A-506·송장 A-510(3-F 스펙 3절). 204 는 본문이 없고, 송장 입력에 상태 칸은 문서에 없다(실리면 422)
		for (String path : java.util.List.of("~1api~1admin~1shop~1orders~1{orderNo}~1transition", "~1api~1admin~1shop~1orders~1{orderNo}~1shipment")) {
			JsonNode r = written.at("/paths/" + path + "/post/responses");
			assertThat(fieldNames(r)).as(path).containsExactlyInAnyOrder("204", "400", "401", "403", "404", "409", "422", "429");
			assertThat(r.at("/204/content").isMissingNode()).as(path).isTrue();
			for (String code : java.util.List.of("400", "401", "403", "404", "409", "422", "429")) {
				assertThat(r.at("/" + code + "/content/application~1problem+json/schema/$ref").asString()).as(path + " " + code)
					.isEqualTo("#/components/schemas/ProblemDetail");
			}
			assertThat(written.at("/paths/" + path).toString()).as(path).doesNotContain("\"example");
		}
		assertThat(written.at("/paths/~1api~1admin~1shop~1orders~1{orderNo}~1transition/post/requestBody/content/application~1json/schema/$ref")
			.asString()).isEqualTo("#/components/schemas/TransitionInput");
		assertThat(written.at("/paths/~1api~1admin~1shop~1orders~1{orderNo}~1shipment/post/requestBody/content/application~1json/schema/$ref")
			.asString()).isEqualTo("#/components/schemas/ShipmentInput");
		assertThat(fieldNames(written.at("/components/schemas/TransitionInput/properties"))).containsExactlyInAnyOrder("from", "to");
		assertThat(fieldNames(written.at("/components/schemas/ShipmentInput/properties"))).containsExactlyInAnyOrder("from", "carrier",
				"tracking_no");
		for (String schema : java.util.List.of("TransitionInput", "ShipmentInput")) {
			assertThat(written.at("/components/schemas/" + schema).toString()).as(schema).doesNotContain("\"example");
		}
		// 손님 주문 P-501·P-502·P-504·P-510(3-F 스펙 3절). 비회원 조회의 실패는 errors 칸 없는 한 몸 404, 구매확정 204 는 본문이 없다
		java.util.Map<String, java.util.List<String>> mine = java.util.Map.of("~1api~1shop~1orders/get", java.util.List.of("200", "401", "422"),
				"~1api~1shop~1orders~1{orderNo}/get", java.util.List.of("200", "404"), "~1api~1shop~1orders~1guest/post",
				java.util.List.of("200", "400", "403", "404", "429"), "~1api~1shop~1orders~1{orderNo}~1confirm/post",
				java.util.List.of("204", "403", "404", "409"));
		mine.forEach((path, codes) -> {
			JsonNode r = written.at("/paths/" + path + "/responses");
			assertThat(fieldNames(r)).as(path).containsExactlyInAnyOrderElementsOf(codes);
			for (String code : codes.subList(1, codes.size())) {
				assertThat(r.at("/" + code + "/content/application~1problem+json/schema/$ref").asString()).as(path + " " + code)
					.isEqualTo("#/components/schemas/ProblemDetail");
			}
			assertThat(written.at("/paths/" + path).toString()).as(path).doesNotContain("\"example");
		});
		java.util.Map.of("~1api~1shop~1orders/get", "MyOrderList", "~1api~1shop~1orders~1{orderNo}/get", "MyOrder",
				"~1api~1shop~1orders~1guest/post", "GuestFound")
			.forEach((path, schema) -> assertThat(written.at("/paths/" + path + "/responses/200/content/*~1*/schema/$ref").asString())
				.as(path).isEqualTo("#/components/schemas/" + schema));
		assertThat(written.at("/paths/~1api~1shop~1orders~1{orderNo}~1confirm/post/responses/204/content").isMissingNode()).isTrue();
		assertThat(written.at("/paths/~1api~1shop~1orders~1guest/post/requestBody/content/application~1json/schema/$ref").asString())
			.isEqualTo("#/components/schemas/GuestLookup");
		assertThat(fieldNames(written.at("/components/schemas/MyOrderList/properties"))).containsExactlyInAnyOrder("page", "has_next",
				"items");
		assertThat(fieldNames(written.at("/components/schemas/MyOrderRow/properties"))).containsExactlyInAnyOrder("order_no", "status",
				"created_at", "total_amount", "first_item_name", "item_count");
		assertThat(fieldNames(written.at("/components/schemas/MyOrder/properties"))).containsExactlyInAnyOrder("order_no", "status",
				"created_at", "delivered_at", "subtotal_amount", "discount_amount", "shipping_fee", "total_amount", "orderer_email",
				"orderer_phone", "receiver_name", "receiver_phone", "postcode", "address1", "address2", "delivery_memo", "items", "shipments",
				"refunds", "returns");
		assertThat(written.at("/components/schemas/MyOrder/properties/returns/items/$ref").asString()).isEqualTo("#/components/schemas/ReturnView");
		assertThat(fieldNames(written.at("/components/schemas/GuestLookup/properties"))).containsExactlyInAnyOrder("order_no", "contact");
		assertThat(fieldNames(written.at("/components/schemas/GuestFound/properties"))).containsExactly("order_no");
		for (String nullable : java.util.List.of("delivered_at", "postcode", "address2", "delivery_memo")) {
			assertThat(written.at("/components/schemas/MyOrder/properties/" + nullable + "/type").toString()).as(nullable).contains("null");
		}
		for (String schema : java.util.List.of("MyOrderList", "MyOrderRow", "MyOrder", "GuestLookup", "GuestFound")) {
			assertThat(written.at("/components/schemas/" + schema).toString()).as(schema).doesNotContain("\"example");
		}
		// 취소·환불 입구 넷(3-G 스펙 3절). 금액은 서버가 셈하므로 입력에 금액·상태 칸이 없다. 커밋 뒤의 PG 결과는 상태 코드가 아니라 result 칸
		java.util.Map<String, java.util.List<String>> refund = java.util.Map.of("~1api~1shop~1orders~1{orderNo}~1cancel",
				java.util.List.of("200", "400", "403", "404", "409", "422"), "~1api~1shop~1orders~1{orderNo}~1refunds",
				java.util.List.of("201", "200", "400", "403", "404", "409", "422"), "~1api~1admin~1shop~1orders~1{orderNo}~1cancel",
				java.util.List.of("200", "400", "401", "403", "404", "409", "422", "429", "500"),
				"~1api~1admin~1shop~1orders~1{orderNo}~1refunds",
				java.util.List.of("201", "200", "400", "401", "403", "404", "409", "422", "429", "500"));
		refund.forEach((path, codes) -> {
			JsonNode r = written.at("/paths/" + path + "/post/responses");
			assertThat(fieldNames(r)).as(path).containsExactlyInAnyOrderElementsOf(codes);
			String schema = path.endsWith("cancel") ? "CancelResult" : "RefundAccepted";
			for (String code : codes) {
				assertThat(r.at("/" + code + "/content/" + (code.startsWith("2") ? "*~1*" : "application~1problem+json") + "/schema/$ref")
					.asString()).as(path + " " + code).isEqualTo("#/components/schemas/" + (code.startsWith("2") ? schema : "ProblemDetail"));
			}
			assertThat(written.at("/paths/" + path + "/post/requestBody/content/application~1json/schema/$ref").asString()).as(path)
				.isEqualTo("#/components/schemas/" + (path.endsWith("cancel") ? "CancelInput" : "RefundInput"));
			assertThat(written.at("/paths/" + path).toString()).as(path).doesNotContain("\"example");
		});
		// 실행·다시 확인(3-G 스펙 3절). 본문이 없고, 커밋 뒤의 PG 결과는 result 칸. busy·changed 409, 설정 꺼짐 503, 기록 실패 500
		for (String action : java.util.List.of("execute", "recheck")) {
			String path = "~1api~1admin~1shop~1orders~1{orderNo}~1refunds~1{refundId}~1" + action;
			JsonNode r = written.at("/paths/" + path + "/post/responses");
			assertThat(fieldNames(r)).as(path).containsExactlyInAnyOrder("200", "401", "403", "404", "409", "429", "500", "503");
			assertThat(r.at("/200/content/*~1*/schema/$ref").asString()).as(path).isEqualTo("#/components/schemas/RefundResult");
			for (String code : java.util.List.of("401", "403", "404", "409", "429", "500", "503")) {
				assertThat(r.at("/" + code + "/content/application~1problem+json/schema/$ref").asString()).as(path + " " + code)
					.isEqualTo("#/components/schemas/ProblemDetail");
			}
			assertThat(written.at("/paths/" + path + "/post/requestBody").isMissingNode()).as(path).isTrue();
			assertThat(written.at("/paths/" + path).toString()).as(path).doesNotContain("\"example");
		}
		// 거부(204 — 재인증 없음)·사람 확인(결제사 확인은 조회하므로 설정 꺼짐 503). 사유는 몸에
		String reject = "~1api~1admin~1shop~1orders~1{orderNo}~1refunds~1{refundId}~1reject";
		String resolve = "~1api~1admin~1shop~1orders~1{orderNo}~1refunds~1{refundId}~1resolve";
		assertThat(fieldNames(written.at("/paths/" + reject + "/post/responses"))).containsExactlyInAnyOrder("204", "400", "401", "403", "404",
				"409", "422", "429");
		assertThat(written.at("/paths/" + reject + "/post/responses/204/content").isMissingNode()).isTrue();
		assertThat(fieldNames(written.at("/paths/" + resolve + "/post/responses"))).containsExactlyInAnyOrder("200", "400", "401", "403", "404",
				"409", "422", "429", "503");
		assertThat(written.at("/paths/" + resolve + "/post/responses/200/content/*~1*/schema/$ref").asString())
			.isEqualTo("#/components/schemas/RefundResult");
		for (String path : java.util.List.of(reject, resolve)) {
			JsonNode r = written.at("/paths/" + path + "/post/responses");
			for (String code : java.util.List.of("400", "401", "403", "404", "409", "422", "429")) {
				assertThat(r.at("/" + code + "/content/application~1problem+json/schema/$ref").asString()).as(path + " " + code)
					.isEqualTo("#/components/schemas/ProblemDetail");
			}
			assertThat(written.at("/paths/" + path + "/post/requestBody/content/application~1json/schema/$ref").asString()).as(path)
				.isEqualTo("#/components/schemas/" + (path.equals(reject) ? "RejectInput" : "ResolveInput"));
			assertThat(written.at("/paths/" + path).toString()).as(path).doesNotContain("\"example");
		}
		assertThat(fieldNames(written.at("/components/schemas/RejectInput/properties"))).containsExactly("reason");
		assertThat(fieldNames(written.at("/components/schemas/ResolveInput/properties"))).containsExactlyInAnyOrder("reason", "direct");
		assertThat(fieldNames(written.at("/components/schemas/RefundResult/properties"))).containsExactlyInAnyOrder("refund_id", "status",
				"result", "pg_code", "done_via");
		for (String nullable : java.util.List.of("pg_code", "done_via")) {
			assertThat(written.at("/components/schemas/RefundResult/properties/" + nullable + "/type").toString()).as(nullable).contains("null");
		}
		assertThat(written.at("/components/schemas/RefundResult").toString()).doesNotContain("\"example");
		assertThat(fieldNames(written.at("/components/schemas/RefundInput/properties"))).containsExactlyInAnyOrder("request_key", "items",
				"reason");
		assertThat(fieldNames(written.at("/components/schemas/RefundItemInput/properties"))).containsExactlyInAnyOrder("order_item_id",
				"quantity");
		assertThat(fieldNames(written.at("/components/schemas/CancelInput/properties"))).containsExactlyInAnyOrder("request_key", "reason");
		assertThat(fieldNames(written.at("/components/schemas/RefundAccepted/properties"))).containsExactlyInAnyOrder("refund_id", "amount",
				"status", "result");
		assertThat(fieldNames(written.at("/components/schemas/CancelResult/properties"))).containsExactlyInAnyOrder("order_status", "refund",
				"result");
		assertThat(fieldNames(written.at("/components/schemas/RefundBrief/properties"))).containsExactlyInAnyOrder("id", "status", "amount");
		for (String nullable : java.util.List.of("RefundAccepted/properties/result", "CancelResult/properties/result")) {
			assertThat(written.at("/components/schemas/" + nullable + "/type").toString()).as(nullable).contains("null");
		}
		for (String schema : java.util.List.of("RefundInput", "RefundItemInput", "CancelInput", "RefundAccepted", "CancelResult",
				"RefundBrief")) {
			assertThat(written.at("/components/schemas/" + schema).toString()).as(schema).doesNotContain("\"example");
		}
		// 반품 요청 P-511(3-H 스펙 3절·PH-3). 금액·배송비·귀책·상태 칸이 없고 요청 키도 없다
		JsonNode ret = written.at("/paths/~1api~1shop~1orders~1{orderNo}~1returns/post");
		assertThat(fieldNames(ret.get("responses"))).containsExactlyInAnyOrder("201", "400", "403", "404", "409", "422");
		assertThat(ret.at("/responses/201/content/*~1*/schema/$ref").asString()).isEqualTo("#/components/schemas/ReturnAccepted");
		for (String code : java.util.List.of("400", "403", "404", "409", "422")) {
			assertThat(ret.at("/responses/" + code + "/content/application~1problem+json/schema/$ref").asString()).as(code)
				.isEqualTo("#/components/schemas/ProblemDetail");
		}
		assertThat(ret.at("/requestBody/content/application~1json/schema/$ref").asString()).isEqualTo("#/components/schemas/ReturnInput");
		assertThat(fieldNames(written.at("/components/schemas/ReturnInput/properties"))).containsExactlyInAnyOrder("items", "reason");
		assertThat(written.at("/components/schemas/ReturnInput/properties/items/items/$ref").asString())
			.isEqualTo("#/components/schemas/ReturnItemInput");
		// 3-H3 SP-1: 교환 옵션 수량은 선택(생략하면 서버가 교환 단위 먼저로 정한다)
		assertThat(fieldNames(written.at("/components/schemas/ReturnItemInput/properties"))).containsExactlyInAnyOrder("order_item_id",
				"quantity", "exchanged_quantity");
		assertThat(written.at("/components/schemas/ReturnItemInput/properties/exchanged_quantity/type").toString()).contains("null");
		assertThat(fieldNames(written.at("/components/schemas/ReturnAccepted/properties"))).containsExactly("return_id");
		for (String schema : java.util.List.of("ReturnInput", "ReturnItemInput", "ReturnAccepted")) {
			assertThat(written.at("/components/schemas/" + schema).toString()).as(schema).doesNotContain("\"example");
		}
		// 반품 관리 셋(3-H 스펙 3절). 수거 확인은 귀책만, 거부는 3-G 거부 본문, 정산은 본문 없음·재인증·커밋 뒤 PG 결과는 refund.result
		String returns = "~1api~1admin~1shop~1orders~1{orderNo}~1returns~1{returnId}~1";
		Map<String, java.util.List<String>> returnCodes = Map.of("collect", java.util.List.of("200", "400", "401", "403", "404", "409", "422", "429"),
				"reject", java.util.List.of("204", "400", "401", "403", "404", "409", "422", "429"),
				"settle", java.util.List.of("200", "401", "403", "404", "409", "422", "429", "500"));
		returnCodes.forEach((action, codes) -> {
			JsonNode r = written.at("/paths/" + returns + action + "/post/responses");
			assertThat(fieldNames(r)).as(action).containsExactlyInAnyOrderElementsOf(codes);
			for (String code : codes) {
				if (!code.startsWith("2")) {
					assertThat(r.at("/" + code + "/content/application~1problem+json/schema/$ref").asString()).as(action + " " + code)
						.isEqualTo("#/components/schemas/ProblemDetail");
				}
			}
			assertThat(written.at("/paths/" + returns + action).toString()).as(action).doesNotContain("\"example");
		});
		assertThat(written.at("/paths/" + returns + "collect/post/responses/200/content/*~1*/schema/$ref").asString())
			.isEqualTo("#/components/schemas/ReturnCollected");
		assertThat(written.at("/paths/" + returns + "collect/post/requestBody/content/application~1json/schema/$ref").asString())
			.isEqualTo("#/components/schemas/CollectInput");
		assertThat(written.at("/paths/" + returns + "reject/post/responses/204/content").isMissingNode()).isTrue();
		assertThat(written.at("/paths/" + returns + "reject/post/requestBody/content/application~1json/schema/$ref").asString())
			.isEqualTo("#/components/schemas/RejectInput");
		assertThat(written.at("/paths/" + returns + "settle/post/responses/200/content/*~1*/schema/$ref").asString())
			.isEqualTo("#/components/schemas/ReturnSettled");
		assertThat(written.at("/paths/" + returns + "settle/post/requestBody").isMissingNode()).isTrue();
		assertThat(fieldNames(written.at("/components/schemas/CollectInput/properties"))).containsExactly("fault");
		assertThat(fieldNames(written.at("/components/schemas/ReturnCollected/properties"))).containsExactlyInAnyOrder("return_id", "status",
				"fee_policy", "fee_amount");
		assertThat(fieldNames(written.at("/components/schemas/ReturnSettled/properties"))).containsExactlyInAnyOrder("return_id", "status",
				"refund");
		assertThat(written.at("/components/schemas/ReturnSettled/properties/refund/$ref").asString())
			.isEqualTo("#/components/schemas/ReturnRefund");
		assertThat(fieldNames(written.at("/components/schemas/ReturnRefund/properties"))).containsExactlyInAnyOrder("id", "status", "amount",
				"result");
		assertThat(written.at("/components/schemas/ReturnRefund/properties/result/type").toString()).contains("null");
		for (String schema : java.util.List.of("CollectInput", "ReturnCollected", "ReturnSettled", "ReturnRefund")) {
			assertThat(written.at("/components/schemas/" + schema).toString()).as(schema).doesNotContain("\"example");
		}
		// 고를 조합·교환 요청 P-512(3-H2 스펙 3절·PX-21). 금액·상태 칸이 없고 요청 키도 없다
		JsonNode choices = written.at("/paths/~1api~1shop~1orders~1{orderNo}~1items~1{itemId}~1exchange-options/get");
		assertThat(fieldNames(choices.get("responses"))).containsExactlyInAnyOrder("200", "404");
		assertThat(choices.at("/responses/200/content/*~1*/schema/items/$ref").asString()).isEqualTo("#/components/schemas/ExchangeOption");
		assertThat(choices.at("/responses/404/content/application~1problem+json/schema/$ref").asString())
			.isEqualTo("#/components/schemas/ProblemDetail");
		assertThat(fieldNames(written.at("/components/schemas/ExchangeOption/properties"))).containsExactlyInAnyOrder("variant_id",
				"option_label", "unit_difference", "in_stock");
		JsonNode exchange = written.at("/paths/~1api~1shop~1orders~1{orderNo}~1exchanges/post");
		assertThat(fieldNames(exchange.get("responses"))).containsExactlyInAnyOrder("201", "400", "403", "404", "409", "422");
		assertThat(exchange.at("/responses/201/content/*~1*/schema/$ref").asString()).isEqualTo("#/components/schemas/ExchangeAccepted");
		for (String code : java.util.List.of("400", "403", "404", "409", "422")) {
			assertThat(exchange.at("/responses/" + code + "/content/application~1problem+json/schema/$ref").asString()).as(code)
				.isEqualTo("#/components/schemas/ProblemDetail");
		}
		assertThat(exchange.at("/requestBody/content/application~1json/schema/$ref").asString()).isEqualTo("#/components/schemas/ExchangeInput");
		assertThat(fieldNames(written.at("/components/schemas/ExchangeInput/properties"))).containsExactlyInAnyOrder("order_item_id", "quantity",
				"variant_id", "reason");
		assertThat(fieldNames(written.at("/components/schemas/ExchangeAccepted/properties"))).containsExactlyInAnyOrder("return_id",
				"price_difference");
		// 교환 수거 확인·거부·완료(3-H2 스펙 3절). 수거 확인·완료는 본문 없음, 거부는 3-G 거부 본문. 완료의 500 은 send 의 기록 실패(정산과 같다).
		// 3-H2b 차액 결제 다시 확인(본문 없음, 3-E 반영 꼴의 결과·설정 꺼짐 503)·차액 직접 받음(거부 본문)
		String exchanges = "~1api~1admin~1shop~1orders~1{orderNo}~1exchanges~1{returnId}~1";
		Map<String, java.util.List<String>> exchangeCodes = Map.of("collect", java.util.List.of("204", "401", "403", "404", "409", "429"),
				"reject", java.util.List.of("204", "400", "401", "403", "404", "409", "422", "429"),
				"complete", java.util.List.of("200", "401", "403", "404", "409", "422", "429", "500"),
				"payment~1recheck", java.util.List.of("200", "401", "403", "404", "409", "429", "500", "502", "503"),
				"paid-directly", java.util.List.of("204", "400", "401", "403", "404", "409", "422", "429"),
				"waive-difference", java.util.List.of("204", "400", "401", "403", "404", "409", "422", "429"));
		exchangeCodes.forEach((action, codes) -> {
			JsonNode r = written.at("/paths/" + exchanges + action + "/post/responses");
			assertThat(fieldNames(r)).as(action).containsExactlyInAnyOrderElementsOf(codes);
			assertThat(r.at("/204/content").isMissingNode()).as(action).isTrue();
			for (String code : codes) {
				if (!code.startsWith("2")) {
					assertThat(r.at("/" + code + "/content/application~1problem+json/schema/$ref").asString()).as(action + " " + code)
						.isEqualTo("#/components/schemas/ProblemDetail");
				}
			}
			assertThat(written.at("/paths/" + exchanges + action).toString()).as(action).doesNotContain("\"example");
		});
		assertThat(written.at("/paths/" + exchanges + "collect/post/requestBody").isMissingNode()).isTrue();
		assertThat(written.at("/paths/" + exchanges + "complete/post/requestBody").isMissingNode()).isTrue();
		assertThat(written.at("/paths/" + exchanges + "reject/post/requestBody/content/application~1json/schema/$ref").asString())
			.isEqualTo("#/components/schemas/RejectInput");
		assertThat(written.at("/paths/" + exchanges + "complete/post/responses/200/content/*~1*/schema/$ref").asString())
			.isEqualTo("#/components/schemas/ExchangeCompleted");
		assertThat(written.at("/paths/" + exchanges + "payment~1recheck/post/requestBody").isMissingNode()).isTrue();
		assertThat(written.at("/paths/" + exchanges + "payment~1recheck/post/responses/200/content/*~1*/schema/$ref").asString())
			.isEqualTo("#/components/schemas/ResolveResult");
		for (String action : java.util.List.of("paid-directly", "waive-difference")) {
			assertThat(written.at("/paths/" + exchanges + action + "/post/requestBody/content/application~1json/schema/$ref").asString())
				.isEqualTo("#/components/schemas/RejectInput");
		}
		assertThat(fieldNames(written.at("/components/schemas/ExchangeCompleted/properties"))).containsExactlyInAnyOrder("return_id",
				"order_status", "refund");
		assertThat(written.at("/components/schemas/ExchangeCompleted/properties/refund/oneOf/0/$ref").asString())
			.isEqualTo("#/components/schemas/ReturnRefund");
		assertThat(written.at("/components/schemas/ExchangeCompleted/properties/refund/oneOf/1/type").asString()).isEqualTo("null");
		for (String schema : java.util.List.of("ExchangeOption", "ExchangeInput", "ExchangeAccepted", "ExchangeCompleted")) {
			assertThat(written.at("/components/schemas/" + schema).toString()).as(schema).doesNotContain("\"example");
		}
		// 웹훅 수신 P-905(3-E 스펙 3절·PE-6). 200·400 은 빈 본문이고 400 사유를 알리지 않는다
		JsonNode hook = written.at("/paths/~1api~1webhooks~1payment~1{pg}");
		assertThat(fieldNames(hook)).containsExactly("post");
		assertThat(fieldNames(hook.at("/post/responses"))).containsExactlyInAnyOrder("200", "400", "404", "413", "500");
		for (String code : java.util.List.of("200", "400")) {
			assertThat(hook.at("/post/responses/" + code + "/content").isMissingNode()).as(code).isTrue();
		}
		for (String code : java.util.List.of("404", "413", "500")) {
			assertThat(hook.at("/post/responses/" + code + "/content/application~1problem+json/schema/$ref").asString()).as(code)
				.isEqualTo("#/components/schemas/ProblemDetail");
		}
		assertThat(hook.toString()).contains("응답 본문이 없다, 400 사유를 알리지 않는다").doesNotContain("\"example");
		// 결제 준비 P-407·승인 P-408(3-D 스펙 3절). 금액은 서버 값이고 승인 응답은 셋뿐이다. 키·금액은 선택 칸(함께 있거나 함께 없다).
		// 교환 차액 결제 P-514 준비·승인(3-H2 스펙 3절)은 같은 코드 집합이다
		java.util.Map<String, java.util.List<String>> pay = java.util.Map.of("~1api~1shop~1orders~1{orderNo}~1payment/get",
				java.util.List.of("200", "404", "409", "503"), "~1api~1shop~1payments~1confirm/post",
				java.util.List.of("200", "400", "403", "404", "409", "422", "429", "500", "502", "503"),
				"~1api~1shop~1orders~1{orderNo}~1exchanges~1{returnId}~1payment/get", java.util.List.of("200", "404", "409", "503"),
				"~1api~1shop~1exchange-payments~1confirm/post",
				java.util.List.of("200", "400", "403", "404", "409", "422", "429", "500", "502", "503"));
		pay.forEach((path, codes) -> {
			JsonNode r = written.at("/paths/" + path + "/responses");
			assertThat(fieldNames(r)).as(path).containsExactlyInAnyOrderElementsOf(codes);
			for (String code : codes.subList(1, codes.size())) {
				assertThat(r.at("/" + code + "/content/application~1problem+json/schema/$ref").asString()).as(path + " " + code)
					.isEqualTo("#/components/schemas/ProblemDetail");
			}
			assertThat(written.at("/paths/" + path).toString()).as(path).doesNotContain("\"example");
		});
		assertThat(written.at("/paths/~1api~1shop~1orders~1{orderNo}~1payment/get/responses/200/content/*~1*/schema/$ref").asString())
			.isEqualTo("#/components/schemas/PaymentStart");
		assertThat(written.at("/paths/~1api~1shop~1payments~1confirm/post/requestBody/content/application~1json/schema/$ref").asString())
			.isEqualTo("#/components/schemas/ConfirmInput");
		assertThat(written.at("/paths/~1api~1shop~1payments~1confirm/post/responses/200/content/*~1*/schema/$ref").asString())
			.isEqualTo("#/components/schemas/ConfirmResult");
		assertThat(fieldNames(written.at("/components/schemas/PaymentStart/properties"))).containsExactlyInAnyOrder("order_no",
				"order_name", "amount", "client_key", "success_url", "fail_url");
		assertThat(fieldNames(written.at("/components/schemas/ConfirmInput/properties"))).containsExactlyInAnyOrder("order_no",
				"payment_key", "amount");
		assertThat(written.at("/components/schemas/ConfirmInput/properties/payment_key/type").toString()).contains("null");
		assertThat(written.at("/components/schemas/ConfirmInput/properties/amount/type").toString()).contains("null").contains("string");
		assertThat(fieldNames(written.at("/components/schemas/ConfirmResult/properties"))).containsExactlyInAnyOrder("order_no",
				"status", "total_amount");
		for (String schema : java.util.List.of("PaymentStart", "ConfirmInput", "ConfirmResult")) {
			assertThat(written.at("/components/schemas/" + schema).toString()).as(schema).doesNotContain("\"example");
		}
		assertThat(written.at("/paths/~1api~1shop~1orders~1{orderNo}~1exchanges~1{returnId}~1payment/get/responses/200/content/*~1*/schema/$ref")
			.asString()).isEqualTo("#/components/schemas/ExchangePaymentStart");
		assertThat(written.at("/paths/~1api~1shop~1exchange-payments~1confirm/post/requestBody/content/application~1json/schema/$ref").asString())
			.isEqualTo("#/components/schemas/ExchangeConfirmInput");
		assertThat(written.at("/paths/~1api~1shop~1exchange-payments~1confirm/post/responses/200/content/*~1*/schema/$ref").asString())
			.isEqualTo("#/components/schemas/ExchangeConfirmResult");
		assertThat(fieldNames(written.at("/components/schemas/ExchangePaymentStart/properties"))).containsExactlyInAnyOrder("order_id",
				"order_name", "amount", "client_key", "success_url", "fail_url");
		assertThat(fieldNames(written.at("/components/schemas/ExchangeConfirmInput/properties"))).containsExactlyInAnyOrder("return_id",
				"payment_key", "amount");
		assertThat(written.at("/components/schemas/ExchangeConfirmInput/properties/payment_key/type").toString()).contains("null");
		assertThat(written.at("/components/schemas/ExchangeConfirmInput/properties/amount/type").toString()).contains("null").contains("string");
		assertThat(fieldNames(written.at("/components/schemas/ExchangeConfirmResult/properties"))).containsExactlyInAnyOrder("order_no",
				"status", "amount");
		for (String schema : java.util.List.of("ExchangePaymentStart", "ExchangeConfirmInput", "ExchangeConfirmResult")) {
			assertThat(written.at("/components/schemas/" + schema).toString()).as(schema).doesNotContain("\"example");
		}
		assertThat(written.at("/paths/~1api~1admin~1shop~1terms/post/responses/201/content/*~1*/schema/$ref").asString())
			.isEqualTo("#/components/schemas/TermsCreated");
		assertThat(written.at("/paths/~1api~1admin~1shop~1terms/get/responses/200/content/*~1*/schema/items/$ref").asString())
			.isEqualTo("#/components/schemas/TermsItem");
		assertThat(fieldNames(written.at("/components/schemas/TermsView/properties"))).containsExactlyInAnyOrder("id", "kind",
				"version", "body", "effective_at", "is_required");
		assertThat(fieldNames(written.at("/components/schemas/TermsItem/properties"))).containsExactlyInAnyOrder("id", "kind",
				"version", "body", "effective_at", "is_required", "in_force", "retired_at");
		assertThat(fieldNames(written.at("/components/schemas/TermsInput/properties"))).containsExactlyInAnyOrder("kind",
				"version", "body", "effective_at", "is_required");
		assertThat(fieldNames(written.at("/components/schemas/TermsCreated/properties"))).containsExactly("id");
		// A-512 자동 구매확정 칸(3-F 스펙 PF-17) — 입력은 빠지면 그대로, 정수 꼴
		// 3-H 반품 칸 셋(스펙 PH-15) — 입력은 빠지면 그대로, 방식은 글자
		// 3-H2b 차액 미납 일수(스펙 PX-20) — 입력은 빠지면 그대로, 정수 꼴
		assertThat(fieldNames(written.at("/components/schemas/PolicyView/properties"))).containsExactlyInAnyOrder(
				"shipping_flat_fee", "shipping_free_threshold", "order_auto_confirm_days", "order_return_days", "order_return_fee_policy",
				"order_return_fee_amount", "order_exchange_unpaid_days");
		assertThat(fieldNames(written.at("/components/schemas/PolicyInput/properties"))).containsExactlyInAnyOrder(
				"shipping_flat_fee", "shipping_free_threshold", "order_auto_confirm_days", "order_return_days", "order_return_fee_policy",
				"order_return_fee_amount", "order_exchange_unpaid_days");
		assertThat(written.at("/paths/~1api~1admin~1shop~1policy/post/responses/422/description").asString())
			.contains("errors.order_auto_confirm_days").contains("errors.order_return_days").contains("errors.order_return_fee_policy")
			.contains("errors.order_return_fee_amount").contains("errors.order_exchange_unpaid_days");
		assertThat(written.at("/components/schemas/PolicyInput/properties/order_return_fee_policy/type").asString()).isEqualTo("string");
		for (String money : java.util.List.of("shipping_flat_fee", "shipping_free_threshold", "order_auto_confirm_days", "order_return_days",
				"order_return_fee_amount", "order_exchange_unpaid_days")) {
			assertThat(written.at("/components/schemas/PolicyInput/properties/" + money + "/type").asString()).as(money)
				.isEqualTo("integer");
		}
		// A-310 사진 올리기(1-C3 스펙 3.2). 몸통은 파일 바이트 그대로, 두 미디어 형
		JsonNode media = written.at("/paths/~1api~1admin~1pages~1media/post");
		assertThat(fieldNames(media.at("/requestBody/content"))).containsExactlyInAnyOrder("image/jpeg", "image/png");
		assertThat(media.at("/requestBody/required").asBoolean()).isTrue();
		for (String type : java.util.List.of("image~1jpeg", "image~1png")) {
			assertThat(media.at("/requestBody/content/" + type + "/schema/type").asString()).as(type).isEqualTo("string");
			assertThat(media.at("/requestBody/content/" + type + "/schema/format").asString()).as(type).isEqualTo("binary");
		}
		JsonNode mediaResponses = media.get("responses");
		assertThat(fieldNames(mediaResponses)).containsExactlyInAnyOrder("201", "401", "403", "408", "413", "415", "422", "429", "503");
		assertThat(mediaResponses.at("/201/content/*~1*/schema/$ref").asString()).isEqualTo("#/components/schemas/MediaCreated");
		for (String code : java.util.List.of("401", "403", "408", "413", "415", "422", "429", "503")) {
			assertThat(mediaResponses.at("/" + code + "/content/application~1problem+json/schema/$ref").asString())
				.as(code).isEqualTo("#/components/schemas/ProblemDetail");
		}
		// P-214 회원 사진 올리기(Phase 2 스펙 6.3). 몸통·201 은 A-310 과 같은 꼴(편집기가 한 형으로 받는다)
		JsonNode boardMedia = written.at("/paths/~1api~1boards~1{slug}~1media/post");
		assertThat(fieldNames(boardMedia.at("/requestBody/content"))).containsExactlyInAnyOrder("image/jpeg", "image/png");
		assertThat(boardMedia.at("/requestBody/required").asBoolean()).isTrue();
		for (String type : java.util.List.of("image~1jpeg", "image~1png")) {
			assertThat(boardMedia.at("/requestBody/content/" + type + "/schema/type").asString()).as(type).isEqualTo("string");
			assertThat(boardMedia.at("/requestBody/content/" + type + "/schema/format").asString()).as(type).isEqualTo("binary");
		}
		JsonNode boardMediaResponses = boardMedia.get("responses");
		assertThat(fieldNames(boardMediaResponses)).containsExactlyInAnyOrder("201", "401", "403", "404", "408", "413", "415", "422",
				"429", "503");
		assertThat(boardMediaResponses.at("/201/content/*~1*/schema/$ref").asString())
			.isEqualTo("#/components/schemas/MediaCreated");
		for (String code : java.util.List.of("401", "403", "404", "408", "413", "415", "422", "429", "503")) {
			assertThat(boardMediaResponses.at("/" + code + "/content/application~1problem+json/schema/$ref").asString())
				.as(code).isEqualTo("#/components/schemas/ProblemDetail");
		}
		assertThat(fieldNames(written.at("/components/schemas/MediaCreated/properties"))).containsExactlyInAnyOrder("id", "url");
		// 첨부 올리기(2-E2 스펙 6.3). 몸통은 파일 바이트 그대로, 원본 이름은 X-File-Name 머리
		JsonNode attach = written.at("/paths/~1api~1boards~1{slug}~1posts~1{id}~1attachments/post");
		assertThat(fieldNames(attach.at("/requestBody/content"))).containsExactly("application/octet-stream");
		assertThat(attach.at("/requestBody/content/application~1octet-stream/schema/format").asString()).isEqualTo("binary");
		java.util.List<String> headers = new java.util.ArrayList<>();
		for (JsonNode param : attach.get("parameters")) {
			if (param.get("in").asString().equals("header")) {
				headers.add(param.get("name").asString());
			}
		}
		assertThat(headers).containsExactly("X-File-Name");
		JsonNode attachResponses = attach.get("responses");
		assertThat(fieldNames(attachResponses)).containsExactlyInAnyOrder("201", "401", "403", "404", "408", "409", "413", "422",
				"429", "503");
		assertThat(attachResponses.at("/201/content/*~1*/schema/$ref").asString()).isEqualTo("#/components/schemas/AttachmentItem");
		for (String code : java.util.List.of("401", "403", "404", "408", "409", "413", "422", "429", "503")) {
			assertThat(attachResponses.at("/" + code + "/content/application~1problem+json/schema/$ref").asString())
				.as(code).isEqualTo("#/components/schemas/ProblemDetail");
		}
		assertThat(fieldNames(written.at("/components/schemas/AttachmentItem/properties"))).containsExactlyInAnyOrder("id", "name",
				"size");
		// 사진 서빙(1-C3 스펙 6절)과 썸네일 서빙(Phase 2 스펙 6.3). 200 은 두 미디어 형의 바이트
		for (String path : java.util.List.of("~1api~1media~1{id}", "~1api~1media~1{id}~1thumb")) {
			JsonNode serve = written.at("/paths/" + path + "/get/responses");
			assertThat(fieldNames(serve)).as(path).containsExactlyInAnyOrder("200", "404");
			assertThat(fieldNames(serve.at("/200/content"))).as(path).containsExactlyInAnyOrder("image/jpeg", "image/png");
			for (String type : java.util.List.of("image~1jpeg", "image~1png")) {
				assertThat(serve.at("/200/content/" + type + "/schema/type").asString()).as(type).isEqualTo("string");
				assertThat(serve.at("/200/content/" + type + "/schema/format").asString()).as(type).isEqualTo("binary");
			}
			assertThat(serve.at("/404/content/application~1problem+json/schema/$ref").asString()).as(path)
				.isEqualTo("#/components/schemas/ProblemDetail");
		}
		JsonNode problem = written.at("/components/schemas/ProblemDetail/properties");
		assertThat(fieldNames(problem)).contains("detail", "errors").doesNotContain("properties");
		assertThat(problem.at("/errors/additionalProperties/type").asString()).isEqualTo("string");
	}

	static void merge(ObjectNode into, JsonNode from) {
		if (from == null) {
			return;
		}
		for (Iterator<Map.Entry<String, JsonNode>> it = from.properties().iterator(); it.hasNext();) {
			Map.Entry<String, JsonNode> e = it.next();
			into.set(e.getKey(), e.getValue());
		}
	}

	/**
	 * 앱은 spring.jackson.property-naming-strategy=SNAKE_CASE 로 모든 JSON 이름을 바꾸지만 springdoc 은 그 설정을
	 * 따르지 않는다(Jackson 3, 2026-11-13 확인). 같은 규칙을 스키마 속성 이름과 required 에 적용한다.
	 */
	static void snakeCase(JsonNode schemas) {
		schemas.properties().forEach(s -> {
			ObjectNode schema = (ObjectNode) s.getValue();
			if (schema.get("properties") instanceof ObjectNode props) {
				ObjectNode renamed = props.objectNode();
				props.properties().forEach(p -> renamed.set(snake(p.getKey()), p.getValue()));
				schema.set("properties", renamed);
			}
			if (schema.get("required") instanceof tools.jackson.databind.node.ArrayNode req) {
				tools.jackson.databind.node.ArrayNode renamed = req.arrayNode();
				req.forEach(r -> renamed.add(snake(r.asString())));
				schema.set("required", renamed);
			}
		});
	}

	/**
	 * springdoc 은 nullable 객체를 {$ref, type: "null"} 로 내는데 생성기(openapi-typescript)가 null 을 버려 타입이 {@code Colors} 만
	 * 된다. {@code oneOf: [$ref, null]} 로 바꿔 {@code Colors | null} 이 되게 한다(1-D 스펙 17절 9).
	 */
	static void nullableRefs(JsonNode schemas) {
		schemas.properties().forEach(s -> {
			if (s.getValue().get("properties") instanceof ObjectNode props) {
				props.properties().forEach(p -> {
					if (p.getValue() instanceof ObjectNode prop && prop.has("$ref") && "null".equals(prop.path("type").asString(""))) {
						String ref = prop.get("$ref").asString();
						prop.removeAll();
						prop.putArray("oneOf").addObject().put("$ref", ref);
						prop.withArray("oneOf").addObject().put("type", "null");
					}
				});
			}
		});
	}

	/**
	 * Spring 은 ProblemDetail.properties 를 응답 최상위로 펼친다(Jackson mixin 의 @JsonAnyGetter). springdoc 은 이를 모르고
	 * properties 칸을 문서에 적으므로, 우리가 쓰는 확장 멤버(ApiErrors 의 errors: 칸 → 메시지)로 바꾼다.
	 */
	static void problemMembers(JsonNode schema) {
		ObjectNode props = (ObjectNode) schema.get("properties");
		props.remove("properties");
		props.putObject("errors").put("type", "object").putObject("additionalProperties").put("type", "string");
	}

	static String snake(String camel) {
		return camel.replaceAll("([a-z0-9])([A-Z])", "$1_$2").toLowerCase(java.util.Locale.ROOT);
	}

	/** 키를 정렬해 실행마다 같은 파일이 나오게 한다. */
	Object sorted(JsonNode n) {
		return json.convertValue(n, TreeMap.class);
	}

	static java.util.List<String> fieldNames(JsonNode n) {
		java.util.List<String> out = new java.util.ArrayList<>();
		n.properties().forEach(e -> out.add(e.getKey()));
		return out;
	}
}
