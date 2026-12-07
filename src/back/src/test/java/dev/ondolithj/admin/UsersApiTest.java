package dev.ondolithj.admin;

import static org.assertj.core.api.Assertions.assertThat;

import dev.ondolithj.TestHttp;
import dev.ondolithj.auth.AuthFixture;
import dev.ondolithj.mail.FakeSmtp;
import jakarta.mail.Multipart;
import java.net.URLEncoder;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * A-401 목록·A-402 생성(1-B2 스펙 4절, 링크 방식 생성은 1-E 스펙 6.9). 목록은 DB 전체를 보므로 시험마다 고유 접두사를 q 로 걸러
 * 센다. operation_logs 는 비울 수 없으니 시험마다 새 계정으로 센다. 생성 메일은 받기 가짜로 가고 「안 왔다」는 장벽 뒤에 본다.
 */
@ExtendWith(OutputCaptureExtension.class)
class UsersApiTest {

	static final String NO_MAIL = "메일 설정이 없어 계정을 만들 수 없습니다. 비밀번호를 정하는 링크를 메일로 보내야 합니다. "
			+ "관리자 메뉴 「메일 설정」에서 먼저 설정하세요. "
			+ "또는 「사이트 설정」에서 회원가입을 받으면서 이메일 인증을 끄면 가입으로 계정을 받을 수 있습니다.";

	static final String NEW_PASSWORD = "reset-pass-7c1d-not-real";

	static final Duration WAIT = Duration.ofSeconds(10);

	static final AtomicInteger SEQ = new AtomicInteger();

	static final JsonMapper json = JsonMapper.builder().build();

	static AuthFixture f;

	static FakeSmtp smtp;

	@BeforeAll
	static void start() throws Exception {
		f = new AuthFixture();
		// 질의 수를 세려고 pg_stat_statements 를 올린다(OplogApiTest 와 같다)
		f.pg.withCommand("postgres", "-c", "fsync=off", "-c", "shared_preload_libraries=pg_stat_statements");
		f.start(false, "--ondolithj.mail.retry-delays=50ms,50ms");
		f.sql("CREATE EXTENSION pg_stat_statements");
		smtp = FakeSmtp.start(new FakeSmtp.Script());
		f.mail(smtp.port());
		// user.create 를 받은 비-superuser(Q21). 한 번만 넣는다 — key 는 UNIQUE 다
		f.sql("INSERT INTO roles (key, name) VALUES ('probe_create', '시험')");
		f.sql("INSERT INTO role_permissions (role_id, permission_id) SELECT r.id, p.id FROM roles r, permissions p "
				+ "WHERE r.key = 'probe_create' AND p.key IN ('admin.access', 'user.create')");
	}

	@AfterAll
	static void stop() throws InterruptedException {
		try {
			smtp.close();
		}
		finally {
			f.close();
		}
	}

	static String email() {
		return "users" + SEQ.incrementAndGet() + "@ondolith.test";
	}

	record Login(UUID id, TestHttp http) {
	}

	static Login login(String... roles) throws Exception {
		String email = email();
		UUID id = f.user(email, roles);
		return new Login(id, f.loginAs(email));
	}

	/** n명을 한 문장으로 넣는다. 이메일 `<prefix><i>@ondolith.test`, created_at 은 1ms 씩 벌린다(i 가 클수록 최신). */
	static void fill(String prefix, int n) throws SQLException {
		f.sql("""
				INSERT INTO users (email, password_hash, created_at)
				SELECT ?::text || g || '@ondolith.test', 'not-a-hash', now() + g * interval '1 millisecond'
				FROM generate_series(1, ?) g""", prefix, n);
	}

	static String q(String q) {
		return "/api/admin/users?q=" + URLEncoder.encode(q, StandardCharsets.UTF_8);
	}

	static JsonNode ok(HttpResponse<String> r) {
		assertThat(r.statusCode()).as("%s %s", r.uri(), r.body()).isEqualTo(200);
		return json.readTree(r.body());
	}

	static List<String> emails(JsonNode page) {
		List<String> out = new ArrayList<>();
		page.get("items").forEach(it -> out.add(it.get("email").asString()));
		return out;
	}

	static String body(String email, String displayName) {
		Map<String, Object> m = new LinkedHashMap<>();
		m.put("email", email);
		m.put("display_name", displayName);
		return json.writeValueAsString(m);
	}

	static String hash(String email) throws SQLException {
		try (Connection c = f.db(); PreparedStatement s = c.prepareStatement("SELECT password_hash FROM users WHERE email = ?")) {
			s.setString(1, email);
			try (ResultSet r = s.executeQuery()) {
				r.next();
				return r.getString(1);
			}
		}
	}

	static boolean rcpt(String to) {
		return smtp.commands().stream().anyMatch(c -> c.toUpperCase(Locale.ROOT).startsWith("RCPT") && c.contains("<" + to + ">"));
	}

	/** 만들고(201 단언) 장벽 뒤 그 주소로 온 메일. */
	static FakeSmtp.Received created(TestHttp http, String email) throws Exception {
		HttpResponse<String> r = create(http, body(email, "새 사용자"));
		assertThat(r.statusCode()).as(r.body()).isEqualTo(201);
		f.drainMail();
		return smtp.await(email, WAIT);
	}

	static String token(String link) {
		return link.substring(link.indexOf('#') + 1);
	}

	static HttpResponse<String> create(TestHttp http, String body) throws Exception {
		return http.post("/api/admin/users", body);
	}

	static void fieldError(HttpResponse<String> r, String field) {
		assertThat(r.statusCode()).as("%s", r.body()).isEqualTo(422);
		assertThat(json.readTree(r.body()).at("/errors/" + field).isString()).as("%s", r.body()).isTrue();
	}

	static long one(String sql, Object... params) throws SQLException {
		try (Connection c = f.db(); PreparedStatement s = c.prepareStatement(sql)) {
			for (int i = 0; i < params.length; i++) {
				s.setObject(i + 1, params[i]);
			}
			try (ResultSet r = s.executeQuery()) {
				r.next();
				return r.getLong(1);
			}
		}
	}

	/** 앱이 users 에 보낸 질의 수(이 시험의 통계 질의는 뺀다). */
	static long calls() throws SQLException {
		return one("SELECT coalesce(sum(calls), 0) FROM pg_stat_statements "
				+ "WHERE query ILIKE '%users%' AND query NOT ILIKE '%pg_stat_statements%'");
	}

	@Test
	void 목록은_운영자_200_편집자_403() throws Exception {
		assertThat(login("operator").http().get("/api/admin/users").statusCode()).isEqualTo(200);
		assertThat(login("editor").http().get("/api/admin/users").statusCode()).isEqualTo(403);
	}

	@Test
	void 쪽당_50_한_행_더_읽어_has_next() throws Exception {
		String p = "p" + SEQ.incrementAndGet() + "-";
		fill(p, 51);
		TestHttp http = login("operator").http();

		JsonNode p1 = ok(http.get(q(p)));
		assertThat(p1.get("items")).hasSize(50);
		assertThat(p1.get("has_next").asBoolean()).isTrue();
		assertThat(p1.get("page").asInt()).isEqualTo(1);
		assertThat(p1.get("page_size").asInt()).isEqualTo(50);
		assertThat(emails(p1).getFirst()).isEqualTo(p + "51@ondolith.test");
		List<OffsetDateTime> times = new ArrayList<>();
		p1.get("items").forEach(it -> times.add(OffsetDateTime.parse(it.get("created_at").asString())));
		assertThat(times).isSortedAccordingTo(Comparator.reverseOrder());

		JsonNode p2 = ok(http.get("/api/admin/users?page=2&q=" + p));
		assertThat(emails(p2)).containsExactly(p + "1@ondolith.test");
		assertThat(p2.get("has_next").asBoolean()).isFalse();
		assertThat(p2.get("page").asInt()).isEqualTo(2);
	}

	@Test
	void 검색은_이메일과_표시_이름의_일부이고_퍼센트와_밑줄과_역슬래시는_글자_그대로() throws Exception {
		int n = SEQ.incrementAndGet();
		String s = "s" + n;
		f.user(s + "a_b@ondolith.test");
		f.user(s + "axb@ondolith.test");
		UUID pct = f.user(s + "pct@ondolith.test");
		UUID zero = f.user(s + "zero@ondolith.test");
		UUID slash = f.user(s + "slash@ondolith.test");
		UUID plain = f.user(s + "plain@ondolith.test");
		UUID kim = f.user(s + "kim@ondolith.test");
		f.sql("UPDATE users SET display_name = ? WHERE id = ?", "100%-" + n, pct);
		f.sql("UPDATE users SET display_name = ? WHERE id = ?", "1000-" + n, zero);
		f.sql("UPDATE users SET display_name = ? WHERE id = ?", "a\\b-" + n, slash);
		f.sql("UPDATE users SET display_name = ? WHERE id = ?", "ab-" + n, plain);
		f.sql("UPDATE users SET display_name = ? WHERE id = ?", "KimDisplay-" + n, kim);
		TestHttp http = login("operator").http();

		// 이스케이프가 없으면 _ 는 한 글자, % 는 여러 글자, \ 는 다음 글자를 그대로 — 각각 옆 계정이 걸리거나 빠진다
		assertThat(emails(ok(http.get(q(s + "a_b"))))).containsExactly(s + "a_b@ondolith.test");
		assertThat(emails(ok(http.get(q("100%-" + n))))).containsExactly(s + "pct@ondolith.test");
		assertThat(emails(ok(http.get(q("a\\b-" + n))))).containsExactly(s + "slash@ondolith.test");
		// 표시 이름의 일부, 대소문자 무시. 앞뒤 공백은 뺀다
		assertThat(emails(ok(http.get(q("  imdISPLAY-" + n + " "))))).containsExactly(s + "kim@ondolith.test");
		assertThat(emails(ok(http.get(q("S" + n + "KIM@"))))).containsExactly(s + "kim@ondolith.test");
	}

	@Test
	void 공백만인_q_는_조건_없이_목록() throws Exception {
		TestHttp http = login("operator").http();
		JsonNode all = ok(http.get("/api/admin/users"));
		JsonNode blank = ok(http.get("/api/admin/users?q=%20%20"));
		assertThat(blank.get("items")).isNotEmpty().isEqualTo(all.get("items"));
		assertThat(ok(http.get("/api/admin/users?q=")).get("items")).isEqualTo(all.get("items"));
	}

	@Test
	void 쪽과_q_검사() throws Exception {
		TestHttp http = login("operator").http();
		fieldError(http.get("/api/admin/users?page=0"), "page");
		HttpResponse<String> abc = http.get("/api/admin/users?page=abc");
		assertThat(abc.statusCode()).isEqualTo(400);
		assertThat(abc.headers().firstValue("Content-Type")).hasValue("application/problem+json");
		fieldError(http.get(q("a".repeat(201))), "q");
		// PostgreSQL text 는 NUL 을 받지 않는다 — 500 이 아니라 칸 오류(표시 이름과 같은 교훈)
		fieldError(http.get("/api/admin/users?q=a%00b"), "q");
		assertThat(http.get(q("a".repeat(200))).statusCode()).isEqualTo(200);
		assertThat(http.get(q("  " + "a".repeat(200) + "  ")).statusCode()).isEqualTo(200);
		assertThat(http.get("/api/admin/users?page=2147483647").statusCode()).isEqualTo(200);
	}

	@Test
	void 목록_질의는_행_수와_관계없이_같다() throws Exception {
		String p = "c" + SEQ.incrementAndGet() + "-";
		fill(p, 3);
		TestHttp http = login("operator").http();
		long before = calls();
		assertThat(ok(http.get(q(p))).get("items")).hasSize(3);
		long few = calls() - before;

		fill(p + "x", 51);
		before = calls();
		assertThat(ok(http.get(q(p))).get("items")).hasSize(50);
		long many = calls() - before;
		// 인증(ActorQuery) 하나 + 목록 하나. 역할 키는 같은 질의의 집계다
		assertThat(few).isEqualTo(2);
		assertThat(many).isEqualTo(2);
	}

	/** 앱이 users 또는 roles 가 든 문장을 보낸 횟수(user_roles 도 roles 로 센다). */
	static long userOrRoleCalls() throws SQLException {
		return one("SELECT coalesce(sum(calls), 0) FROM pg_stat_statements "
				+ "WHERE (query ILIKE '%users%' OR query ILIKE '%roles%') AND query NOT ILIKE '%pg_stat_statements%'");
	}

	@Test
	void 상세_질의_수는_역할_수와_관계없이_같다() throws Exception {
		List<String> extra = new ArrayList<>();
		for (int i = 0; i < 4; i++) {
			String key = "probe_d" + SEQ.incrementAndGet();
			f.sql("INSERT INTO roles (key, name) VALUES (?, '시험')", key);
			extra.add(key);
		}
		UUID one = f.user(email(), "editor");
		List<String> five = new ArrayList<>(extra);
		five.add("editor");
		UUID many = f.user(email(), five.toArray(String[]::new));
		TestHttp http = login("admin").http();

		long before = userOrRoleCalls();
		assertThat(ok(http.get("/api/admin/users/" + one)).get("roles")).hasSize(1);
		long few = userOrRoleCalls() - before;
		before = userOrRoleCalls();
		assertThat(ok(http.get("/api/admin/users/" + many)).get("roles")).hasSize(5);
		long more = userOrRoleCalls() - before;
		// 인증(ActorQuery) 하나 + 상세 셋(사용자, 가진 역할, 줄 수 있는 역할)
		assertThat(few).isEqualTo(4);
		assertThat(more).isEqualTo(4);
	}

	static List<String> assignableKeys(TestHttp http, UUID user) throws Exception {
		List<String> out = new ArrayList<>();
		ok(http.get("/api/admin/users/" + user)).get("assignable_roles").forEach(r -> out.add(r.get("key").asString()));
		return out;
	}

	@Test
	void 비superuser_의_상세에는_superuser_역할이_없다() throws Exception {
		String key = "probe_s" + SEQ.incrementAndGet();
		f.sql("INSERT INTO roles (key, name) VALUES (?, '시험')", key);
		f.sql("INSERT INTO role_permissions (role_id, permission_id) SELECT r.id, p.id FROM roles r, permissions p "
				+ "WHERE r.key = ? AND p.key IN ('admin.access', 'user.update')", key);
		UUID target = f.user(email(), "editor");
		// R3 이 늘 거절하는 선택지를 내놓지 않는다(1-C1 스펙 9절 M-12)
		assertThat(assignableKeys(login(key).http(), target)).doesNotContain("admin").contains("editor", "operator");
		assertThat(assignableKeys(login("admin").http(), target)).contains("admin", "editor", "operator");
	}

	@Test
	void 목록에_비밀번호_해시와_기준_시각이_없다() throws Exception {
		String email = email();
		f.user(email, "editor");
		HttpResponse<String> r = login("operator").http().get(q(email));
		JsonNode page = ok(r);
		assertThat(emails(page)).containsExactly(email);
		List<String> names = new ArrayList<>();
		page.at("/items/0").properties().forEach(e -> names.add(e.getKey()));
		assertThat(names).containsExactlyInAnyOrder("id", "email", "display_name", "is_active", "roles", "created_at");
		assertThat(page.at("/items/0/roles").toString()).isEqualTo("[\"editor\"]");
		assertThat(r.body()).doesNotContain("password_hash").doesNotContain("sessions_valid_from").doesNotContain("$2a$");
	}

	@Test
	void 역할_없는_계정의_roles_는_빈_배열() throws Exception {
		String email = email();
		f.user(email);
		JsonNode page = ok(login("operator").http().get(q(email)));
		assertThat(page.at("/items/0/roles").isArray()).isTrue();
		assertThat(page.at("/items/0/roles")).isEmpty();
	}

	@Test
	void 생성은_관리자_201_과_user_create_행_운영자는_403() throws Exception {
		Login admin = login("admin");
		HttpResponse<String> r = create(admin.http(), body(email(), "새 사용자"));
		assertThat(r.statusCode()).as(r.body()).isEqualTo(201);
		String id = json.readTree(r.body()).get("id").asString();
		assertThat(one("SELECT count(*) FROM users WHERE id = ?::uuid", id)).isEqualTo(1);
		assertThat(one("SELECT count(*) FROM operation_logs WHERE action = 'user.create' AND target_type = 'user' "
				+ "AND target_id = ? AND actor_user_id = ? AND summary = ''", id, admin.id())).isEqualTo(1);
		assertThat(one("SELECT count(*) FROM operation_logs WHERE actor_user_id = ? AND action <> 'auth.login'",
				admin.id())).isEqualTo(1);

		String other = email();
		Login op = login("operator");
		assertThat(create(op.http(), body(other, "새 사용자")).statusCode()).isEqualTo(403);
		assertThat(one("SELECT count(*) FROM users WHERE email = ?", other)).isZero();
		assertThat(one("SELECT count(*) FROM operation_logs WHERE actor_user_id = ? AND action <> 'auth.login'",
				op.id())).isZero();
	}

	/** Q21 해제(1-E 스펙 6.9.4, S-2 승인): 만든 사람은 비밀번호를 모른다 — 링크는 저장된 주소로만 간다(전제 다섯, 6.9.2). */
	@Test
	void 비superuser_가_user_create_를_받으면_201() throws Exception {
		Login probe = login("probe_create");
		String other = email();
		FakeSmtp.Received got = created(probe.http(), other);
		assertThat(got.message().getSubject()).endsWith("계정이 만들어졌습니다");
		assertThat(one("SELECT count(*) FROM users WHERE email = ?", other)).isEqualTo(1);
		assertThat(one("SELECT count(*) FROM operation_logs o JOIN users u ON o.target_id = u.id::text WHERE "
				+ "o.actor_user_id = ? AND o.action = 'user.create' AND u.email = ?", probe.id(), other)).isEqualTo(1);
		assertThat(one("SELECT count(*) FROM operation_logs WHERE actor_user_id = ? AND action = 'user.denied'", probe.id()))
			.isZero();
		assertThat(one("SELECT count(*) FROM operation_logs WHERE actor_user_id = ? AND action <> 'auth.login'",
				probe.id())).isEqualTo(1);
	}

	@Test
	void 만든_계정은_링크로_정한_비밀번호로_로그인되고_역할이_없다() throws Exception {
		String email = email();
		HttpResponse<String> r = create(login("admin").http(), body(email, " 새 이름 "));
		assertThat(r.statusCode()).as(r.body()).isEqualTo(201);
		f.drainMail();
		String t = token(smtp.await(email, WAIT).firstLink());
		TestHttp owner = f.http();
		assertThat(owner.post("/api/account/password/token", json.writeValueAsString(Map.of("token", t))).statusCode())
			.isEqualTo(204);
		assertThat(owner.post("/api/account/password/complete", json.writeValueAsString(Map.of("password", NEW_PASSWORD)))
			.statusCode()).isEqualTo(204);
		assertThat(one("SELECT count(*) FROM users WHERE email = ? AND email_verified_at IS NOT NULL "
				+ "AND display_name = '새 이름' AND is_active", email)).isEqualTo(1);
		assertThat(one("SELECT count(*) FROM user_roles ur JOIN users u ON u.id = ur.user_id WHERE u.email = ?", email))
			.isZero();
		assertThat(f.http().post("/api/auth/login", AuthFixture.loginBody(email, NEW_PASSWORD)).statusCode()).isEqualTo(204);
	}

	@Test
	void 생성은_비밀번호_칸_없이_201_이고_그_주소로_계정_생성_메일이_간다() throws Exception {
		String email = email();
		FakeSmtp.Received got = created(login("admin").http(), email);
		assertThat(got.rcpts()).containsExactly(email);
		assertThat(got.message().getContentType().toLowerCase(Locale.ROOT)).startsWith("text/plain; charset=utf-8");
		assertThat(got.message().getContent()).isNotInstanceOf(Multipart.class);
		assertThat(got.message().getSubject()).endsWith("계정이 만들어졌습니다");
		assertThat(got.firstLink()).matches("^http://site\\.ondolith\\.test/password/new#[A-Za-z0-9_-]{43}$");
		assertThat(one("SELECT count(*) FROM users WHERE email = ? AND password_hash = '' AND email_verified_at IS NOT NULL",
				email)).isEqualTo(1);
	}

	@Test
	void 생성_응답_작업_로그_앱_로그에_토큰과_링크가_없다(CapturedOutput out) throws Exception {
		Login admin = login("admin");
		String email = email();
		HttpResponse<String> r = create(admin.http(), body(email, "새 사용자"));
		assertThat(r.statusCode()).as(r.body()).isEqualTo(201);
		f.drainMail();
		String link = smtp.await(email, WAIT).firstLink();
		String t = token(link);
		JsonNode created = json.readTree(r.body());
		assertThat(created.propertyNames()).containsExactly("id");
		assertThat(r.body()).doesNotContain(t).doesNotContain("password/new");
		String rows;
		try (Connection c = f.db();
				PreparedStatement q = c.prepareStatement("SELECT coalesce(string_agg(row_to_json(o)::text, ','), '') "
						+ "FROM operation_logs o WHERE o.target_id = ? OR o.actor_user_id = ?")) {
			q.setString(1, created.get("id").asString());
			q.setObject(2, admin.id());
			try (ResultSet rs = q.executeQuery()) {
				rs.next();
				rows = rs.getString(1);
			}
		}
		assertThat(rows).contains("user.create").doesNotContain(t).doesNotContain("password/new");
		assertThat(out.getAll()).doesNotContain(t).doesNotContain(link);
	}

	@Test
	void 본문의_password_로는_로그인되지_않는다() throws Exception {
		String email = email();
		HttpResponse<String> r = create(login("admin").http(), json.writeValueAsString(
				Map.of("email", email, "display_name", "새 사용자", "password", "created-pass-5e8b")));
		assertThat(r.statusCode()).as(r.body()).isEqualTo(201);
		assertThat(hash(email)).isEmpty();
		assertThat(f.http().post("/api/auth/login", AuthFixture.loginBody(email, "created-pass-5e8b")).statusCode())
			.isEqualTo(401);
	}

	@Test
	void 메일_설정이_없으면_409_이고_users_행이_늘지_않는다() throws Exception {
		Login admin = login("admin");
		String email = email();
		long users = one("SELECT count(*) FROM users");
		long tokens = one("SELECT count(*) FROM password_reset_tokens");
		try {
			f.sql("DELETE FROM settings WHERE key LIKE 'mail.%'");
			HttpResponse<String> r = create(admin.http(), body(email, "새 사용자"));
			assertThat(r.statusCode()).as(r.body()).isEqualTo(409);
			assertThat(json.readTree(r.body()).get("detail").asString()).isEqualTo(NO_MAIL);
			assertThat(one("SELECT count(*) FROM users")).isEqualTo(users);
			assertThat(one("SELECT count(*) FROM password_reset_tokens")).isEqualTo(tokens);
			assertThat(one("SELECT count(*) FROM operation_logs WHERE actor_user_id = ? AND action = 'user.create'",
					admin.id())).isZero();
		}
		finally {
			f.mail(smtp.port());
		}
	}

	@Test
	void 만든_계정은_빈_문자열_userNotFoundPassword_아무_10자로_로그인이_모두_401() throws Exception {
		String email = email();
		created(login("admin").http(), email);
		for (String p : List.of("", "userNotFoundPassword", "any-ten-chars-0000")) {
			assertThat(f.http().post("/api/auth/login", AuthFixture.loginBody(email, p)).statusCode()).as(p).isEqualTo(401);
		}
	}

	@Test
	void 롤백된_트랜잭션의_토큰_메일은_장벽_뒤에도_없다() throws Exception {
		TestHttp http = login("admin").http();
		String email = email();
		long users = one("SELECT count(*) FROM users");
		// 커밋 때 던진다(지연 제약 트리거) — 사용자 INSERT·토큰 INSERT 는 지나고 커밋이 실패한다
		f.sql("CREATE FUNCTION reset_reject() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN RAISE EXCEPTION 'reset rejected'; END $$");
		f.sql("CREATE CONSTRAINT TRIGGER reset_reject AFTER INSERT ON password_reset_tokens DEFERRABLE INITIALLY DEFERRED "
				+ "FOR EACH ROW EXECUTE FUNCTION reset_reject()");
		try {
			HttpResponse<String> r = create(http, body(email, "새 사용자"));
			assertThat(r.statusCode()).as(r.body()).isEqualTo(500);
		}
		finally {
			f.sql("DROP TRIGGER reset_reject ON password_reset_tokens");
			f.sql("DROP FUNCTION reset_reject()");
		}
		f.drainMail();
		assertThat(rcpt(email)).isFalse();
		assertThat(one("SELECT count(*) FROM users")).isEqualTo(users);
	}

	@Test
	void 본문의_활성_상태와_역할과_기준_시각은_무시된다() throws Exception {
		String email = email();
		Map<String, Object> m = new LinkedHashMap<>();
		m.put("email", email);
		m.put("display_name", "새 사용자");
		m.put("is_active", false);
		m.put("roles", List.of("admin"));
		m.put("sessions_valid_from", "2000-01-01T00:00:00Z");
		m.put("email_verified_at", null);
		HttpResponse<String> r = create(login("admin").http(), json.writeValueAsString(m));
		assertThat(r.statusCode()).as(r.body()).isEqualTo(201);
		assertThat(one("SELECT count(*) FROM users WHERE email = ? AND is_active AND email_verified_at IS NOT NULL "
				+ "AND sessions_valid_from > now() - interval '1 hour'", email)).isEqualTo(1);
		assertThat(one("SELECT count(*) FROM user_roles ur JOIN users u ON u.id = ur.user_id WHERE u.email = ?", email))
			.isZero();
	}

	@Test
	void 이메일은_소문자로_저장하고_중복은_대소문자가_달라도_409() throws Exception {
		int n = SEQ.incrementAndGet();
		Login admin = login("admin");
		assertThat(create(admin.http(), body(" New" + n + "@Ondolith.test ", "새 사용자")).statusCode())
			.isEqualTo(201);
		assertThat(one("SELECT count(*) FROM users WHERE email = ?", "new" + n + "@ondolith.test")).isEqualTo(1);

		HttpResponse<String> dup = create(admin.http(), body("NEW" + n + "@ondolith.test", "다른 사용자"));
		assertThat(dup.statusCode()).isEqualTo(409);
		assertThat(dup.headers().firstValue("Content-Type")).hasValue("application/problem+json");
		assertThat(json.readTree(dup.body()).get("detail").asString()).isEqualTo("이미 사용 중인 이메일입니다");
		assertThat(dup.body()).doesNotContain("NEW" + n).doesNotContain("new" + n);
		// 409 는 남기지 않는다(스펙 8절)
		assertThat(one("SELECT count(*) FROM operation_logs WHERE actor_user_id = ? AND action = 'user.create'",
				admin.id())).isEqualTo(1);
		// 메일은 저장된(소문자) 주소 하나로 간다(1-E2 계획 해석 5, 검토 I-4)
		f.drainMail();
		assertThat(smtp.await("new" + n + "@ondolith.test", WAIT).rcpts()).containsExactly("new" + n + "@ondolith.test");
		assertThat(smtp.commands()).noneMatch(c -> c.contains("New" + n) || c.contains("NEW" + n));
	}

	@Test
	@Timeout(90)
	void 같은_이메일_동시_생성은_201_하나_409_하나() throws Exception {
		String email = email();
		TestHttp http = login("admin").http();
		String b = body(email, "새 사용자");
		CompletableFuture<HttpResponse<String>> a = http.postAsync("/api/admin/users", b, Duration.ofSeconds(30));
		CompletableFuture<HttpResponse<String>> c = http.postAsync("/api/admin/users", b, Duration.ofSeconds(30));
		List<Integer> codes = new ArrayList<>(
				List.of(a.get(30, TimeUnit.SECONDS).statusCode(), c.get(30, TimeUnit.SECONDS).statusCode()));
		codes.sort(null);
		assertThat(codes).containsExactly(201, 409);
		assertThat(one("SELECT count(*) FROM users WHERE email = ?", email)).isEqualTo(1);
	}

	@Test
	void 표시_이름은_1자에서_100자() throws Exception {
		TestHttp http = login("admin").http();
		for (String bad : new String[] { null, "", "가".repeat(101), "   ", " ", "​", "a\u0000b", "a\nb" }) {
			String email = email();
			HttpResponse<String> r = create(http, body(email, bad));
			fieldError(r, "display_name");
			assertThat(one("SELECT count(*) FROM users WHERE email = ?", email)).isZero();
		}
		assertThat(create(http, body(email(), "가".repeat(100))).statusCode()).isEqualTo(201);
	}

	@Test
	void 생성_본문의_password_는_검사하지도_저장하지도_않는다() throws Exception {
		String email = email();
		HttpResponse<String> r = create(login("admin").http(),
				json.writeValueAsString(Map.of("email", email, "display_name", "새 사용자", "password", "abc")));
		assertThat(r.statusCode()).as(r.body()).isEqualTo(201);
		assertThat(hash(email)).isEmpty();
	}

	@Test
	void 이메일은_설치와_같은_검사() throws Exception {
		TestHttp http = login("admin").http();
		for (String bad : new String[] { null, "", "not-an-email", "a".repeat(250) + "@ondolith.test" }) {
			fieldError(create(http, body(bad, "새 사용자")), "email");
		}
	}

	/**
	 * 받는 주소는 SMTP RCPT·To 로 간다(1-E 스펙 6.12·M-7). @Email 은 로컬 부분의 C1·U+2028·NBSP 를 통과시킨다(20절 24) —
	 * 봉투에 실을 수 없는 주소는 1-E2 계획 해석 3(Ruling 후보)으로 422 다.
	 */
	@Test
	void 생성_이메일에_CR_LF_탭_C1_U2028_NBSP_가_있으면_422_이고_행이_늘지_않는다() throws Exception {
		TestHttp http = login("admin").http();
		long before = one("SELECT count(*) FROM users");
		List<String> bad = List.of("a\r\nb@ondolith.test", "a@ondolith.test\r\nBcc: x@ondolith.test",
				"a\tb@ondolith.test", "a\u0085b@ondolith.test", "a b@ondolith.test", " someone@ondolith.test");
		List<String> wrong = new ArrayList<>();
		for (int i = 0; i < bad.size(); i++) {
			HttpResponse<String> r = create(http, body(bad.get(i), "새 사용자"));
			if (r.statusCode() != 422 || !json.readTree(r.body()).at("/errors/email").isString()) {
				wrong.add(i + "번 줄: " + r.statusCode());
			}
		}
		assertThat(wrong).isEmpty();
		assertThat(one("SELECT count(*) FROM users")).isEqualTo(before);
	}

	@Test
	void 생성_레코드에는_비밀번호_칸이_없다() {
		assertThat(java.util.Arrays.stream(UsersController.CreateUser.class.getRecordComponents())
			.map(java.lang.reflect.RecordComponent::getName)).containsExactly("email", "displayName");
	}

	// ---- A-402 표시 이름 수정(1-E4 스펙 4.4, N-19) ----

	static String nameBody(String displayName) {
		return json.writeValueAsString(Map.of("display_name", displayName));
	}

	static String name(UUID id) throws SQLException {
		try (Connection c = f.db(); PreparedStatement s = c.prepareStatement("SELECT display_name FROM users WHERE id = ?")) {
			s.setObject(1, id);
			try (ResultSet r = s.executeQuery()) {
				r.next();
				return r.getString(1);
			}
		}
	}

	static long nameLogs(UUID actor, UUID target) throws SQLException {
		return one("SELECT count(*) FROM operation_logs WHERE action = 'user.update' AND target_type = 'user' "
				+ "AND target_id = ? AND actor_user_id = ? AND summary = 'display_name'", target.toString(), actor);
	}

	@Test
	void 표시_이름_수정은_NOT_TARGETS_요약은_display_name() throws Exception {
		Login admin = login("admin");
		UUID target = f.user(email());
		f.reauthAt(admin.http(), null);
		HttpResponse<String> r = admin.http().post("/api/admin/users/" + target + "/display-name", nameBody(" 새 이름 "));
		assertThat(r.statusCode()).as(r.body()).isEqualTo(204);
		assertThat(name(target)).isEqualTo("새 이름");
		assertThat(nameLogs(admin.id(), target)).isEqualTo(1);
	}

	@Test
	void 표시_이름_수정은_운영자가_403_이고_행이_늘지_않는다() throws Exception {
		Login op = login("operator");
		UUID target = f.user(email());
		assertThat(op.http().post("/api/admin/users/" + target + "/display-name", nameBody("새 이름")).statusCode())
			.isEqualTo(403);
		assertThat(name(target)).isEmpty();
		assertThat(one("SELECT count(*) FROM operation_logs WHERE actor_user_id = ? AND action <> 'auth.login'",
				op.id())).isZero();
	}

	@Test
	void 표시_이름_수정은_없는_id_와_UUID_가_아닌_경로는_404() throws Exception {
		TestHttp http = login("admin").http();
		HttpResponse<String> r = http.post("/api/admin/users/" + UUID.randomUUID() + "/display-name", nameBody("새 이름"));
		assertThat(r.statusCode()).isEqualTo(404);
		assertThat(json.readTree(r.body()).get("detail").asString()).isEqualTo("사용자를 찾을 수 없습니다");
		assertThat(http.post("/api/admin/users/not-a-uuid/display-name", nameBody("새 이름")).statusCode()).isEqualTo(404);
	}

	@Test
	void 수정_표시_이름은_1자에서_100자() throws Exception {
		Login admin = login("admin");
		UUID target = f.user(email());
		String path = "/api/admin/users/" + target + "/display-name";
		for (String bad : new String[] { "가".repeat(101), "   ", " ", "\u200b", "a\u0000b", "a\nb" }) {
			fieldError(admin.http().post(path, nameBody(bad)), "display_name");
			assertThat(name(target)).isEmpty();
		}
		assertThat(admin.http().post(path, nameBody("가".repeat(100))).statusCode()).isEqualTo(204);
		assertThat(name(target)).isEqualTo("가".repeat(100));
		assertThat(nameLogs(admin.id(), target)).isEqualTo(1);
	}

	/** N-19: 같은 값도 204 이고 기록한다. 자기 계정·비활성 계정도 된다(R6·R2 가 없다). */
	@Test
	void 같은_값도_204_이고_기록한다_자기_계정과_비활성_계정도_된다() throws Exception {
		Login admin = login("admin");
		UUID target = f.user(email());
		String path = "/api/admin/users/" + target + "/display-name";
		assertThat(admin.http().post(path, nameBody("같은 이름")).statusCode()).isEqualTo(204);
		assertThat(admin.http().post(path, nameBody("같은 이름")).statusCode()).isEqualTo(204);
		assertThat(nameLogs(admin.id(), target)).isEqualTo(2);

		assertThat(admin.http().post("/api/admin/users/" + admin.id() + "/display-name", nameBody("내 이름")).statusCode())
			.isEqualTo(204);
		assertThat(name(admin.id())).isEqualTo("내 이름");

		UUID off = f.user(email());
		f.sql("UPDATE users SET is_active = false WHERE id = ?", off);
		assertThat(admin.http().post("/api/admin/users/" + off + "/display-name", nameBody("꺼진 이름")).statusCode())
			.isEqualTo(204);
		assertThat(name(off)).isEqualTo("꺼진 이름");
	}

	@Test
	void 표시_이름_수정은_CSRF_없으면_403_익명은_401() throws Exception {
		Login admin = login("admin");
		UUID target = f.user(email());
		String path = "/api/admin/users/" + target + "/display-name";
		assertThat(admin.http().postRaw(path, nameBody("새 이름")).statusCode()).isEqualTo(403);
		assertThat(f.http().post(path, nameBody("새 이름")).statusCode()).isEqualTo(401);
		assertThat(name(target)).isEmpty();
		assertThat(nameLogs(admin.id(), target)).isZero();
	}

	// --- 1-E3 A-402 상세의 email_verified_at(스펙 7.6) ---

	static JsonNode detailOf(TestHttp http, String email) throws Exception {
		UUID id = f.ctx.getBean(org.springframework.jdbc.core.simple.JdbcClient.class)
			.sql("SELECT id FROM users WHERE email = ?").param(email).query(UUID.class).single();
		return ok(http.get("/api/admin/users/" + id));
	}

	/** 지금 갈래로 가입한다(가입 API — 인증 시각 NULL 로 INSERT). */
	static void signup(String email) throws Exception {
		Map<String, Object> m = new LinkedHashMap<>();
		m.put("email", email);
		m.put("display_name", "가입 회원");
		m.put("password", "signup-pass-3f9a-not-real");
		assertThat(f.http().post("/api/account/signup", json.writeValueAsString(m)).statusCode()).isEqualTo(204);
	}

	/** E3-1: 관리자 생성·설치·백필은 만든 사람이 보증한 주소라 시각이 있다(7.0). */
	@Test
	void 관리자가_만든_계정과_기본_고정물_계정의_상세는_email_verified_at_이_있다() throws Exception {
		Login admin = login("admin");
		String made = email();
		created(admin.http(), made);
		String fixture = email();
		f.user(fixture);
		for (String e : List.of(made, fixture)) {
			assertThat(detailOf(admin.http(), e).get("email_verified_at").isString()).as(e).isTrue();
		}
	}

	/** E3-8: 경고 조건(NULL ∧ password_set 참)의 두 부류 — 인증 끔 동안 가입·비밀번호 방식 미확인. */
	@Test
	void 인증_끔_가입_계정과_비밀번호_방식_미확인_계정은_상세_email_verified_at_이_null_이고_password_set_참() throws Exception {
		Login admin = login("admin");
		String off = email();
		String pending = email();
		try {
			f.sql("INSERT INTO settings (key, value) VALUES ('auth.email_verification_required', 'false')");
			signup(off);
			f.sql("DELETE FROM settings WHERE key LIKE 'auth.%'");
			f.sql("INSERT INTO settings (key, value) VALUES ('auth.signup_method', 'password')");
			signup(pending);
		}
		finally {
			f.sql("DELETE FROM settings WHERE key LIKE 'auth.%'");
		}
		for (String e : List.of(off, pending)) {
			JsonNode d = detailOf(admin.http(), e);
			assertThat(d.get("email_verified_at").isNull()).as(e).isTrue();
			assertThat(d.get("password_set").asBoolean()).as(e).isTrue();
		}
		f.drainMail();
	}

	@Test
	void 링크_방식_가입_직후_상세는_password_set_거짓이고_email_verified_at_null_링크로_정한_뒤_채워진다() throws Exception {
		Login admin = login("admin");
		String e = email();
		signup(e);
		JsonNode before = detailOf(admin.http(), e);
		assertThat(before.get("password_set").asBoolean()).isFalse();
		assertThat(before.get("email_verified_at").isNull()).isTrue();
		f.drainMail();
		String link = smtp.await(e, WAIT).firstLink();
		TestHttp owner = f.http();
		assertThat(owner.post("/api/account/password/token", json.writeValueAsString(Map.of("token", token(link))))
			.statusCode()).isEqualTo(204);
		assertThat(owner.post("/api/account/password/complete", json.writeValueAsString(Map.of("password", NEW_PASSWORD)))
			.statusCode()).isEqualTo(204);
		JsonNode after = detailOf(admin.http(), e);
		assertThat(after.get("password_set").asBoolean()).isTrue();
		assertThat(after.get("email_verified_at").isString()).isTrue();
	}
}
