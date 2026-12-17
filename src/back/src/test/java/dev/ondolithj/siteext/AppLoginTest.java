package dev.ondolithj.siteext;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.ondolithj.TestHttp;
import dev.ondolithj.auth.AuthFixture;
import dev.ondolithj.shared.Refused;
import dev.ondolithj.site.AppSessions;
import dev.ondolithj.site.Phones;
import dev.ondolithj.site.SiteExtension;
import example.site.ExamplePhones;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.sql.ResultSet;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpStatus;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 앱 문자 로그인 P-909(사이트 확장 스펙 3.3·4절 PR3, 원문 §8·§11). 예제 사이트 컨텍스트를 AppApiTest 와 함께 쓴다 — 시험마다 다른 가짜 번호(010-0000-xxxx)와
 * IP(192.0.2.x)를 쓰고, 문자 상한기는 시험마다 새로 끼운다. 문자는 ExamplePhones 가 붙잡는다(실제로 보내지 않는다). 발송 스레드는 하나라 뒤이은 등록 번호의
 * 문자가 붙잡히면 앞 작업이 끝났다.
 */
@ExtendWith(OutputCaptureExtension.class)
class AppLoginTest {

	static final String WRONG = "인증번호가 맞지 않거나 시간이 지났습니다";

	static final Pattern CODE = Pattern.compile("인증번호 (\\d{6}) \\(5분\\)");

	static final JsonMapper JSON = JsonMapper.builder().build();

	static final AtomicInteger PHONES = new AtomicInteger();

	static final AtomicInteger IPS = new AtomicInteger();

	static AuthFixture f;

	static ExamplePhones phones;

	static AppLoginController login;

	static SmsQueue queue;

	static TestHttp http;

	static String key;

	@BeforeAll
	static void up() throws Exception {
		f = SiteFixture.app();
		phones = f.ctx.getBean(ExamplePhones.class);
		// 메서드 보안의 프록시 말고 실제 처리기 — 시험이 상한기 필드를 직접 채운다
		login = org.springframework.test.util.AopTestUtils.getUltimateTargetObject(f.ctx.getBean(AppLoginController.class));
		queue = f.ctx.getBean(SmsQueue.class);
		http = f.http();
		key = f.ctx.getBean(AppKeys.class).issue("login-app", null).key();
	}

	@BeforeEach
	void fresh() throws Exception {
		f.sql("DELETE FROM settings WHERE key = 'api.enabled'");
		f.sql("INSERT INTO settings (key, value) VALUES ('api.enabled', 'true')");
		login.clock(Clock.systemUTC());
	}

	static String phone() {
		return String.format("0100000%04d", PHONES.incrementAndGet());
	}

	static String registered(String subject) {
		String p = phone();
		phones.subjects.put(p, subject);
		return p;
	}

	static String ip() {
		return "192.0.2." + IPS.incrementAndGet();
	}

	static String[] lines(String ip, String token) {
		List<String> h = new ArrayList<>(List.of("X-Origin-Verify: " + SiteFixture.ORIGIN_SECRET, "X-Forwarded-For: " + ip,
				"X-Ondolith-App-Key: " + key));
		if (token != null) {
			h.add("X-Ondolith-Session: " + token);
		}
		return h.toArray(String[]::new);
	}

	/** Flutter 앱과 같은 모양: JSON, 머리글 둘, Origin·쿠키·XSRF 없음. */
	static HttpResponse<String> post(String path, String json, String ip, String token) throws Exception {
		return http.send("POST", path, "application/json", json.getBytes(StandardCharsets.UTF_8), false, false, lines(ip, token));
	}

	static HttpResponse<String> code(String phone, String ip) throws Exception {
		return post("/api/app/auth/code", "{\"phone\":\"" + phone + "\"}", ip, null);
	}

	static HttpResponse<String> verify(String phone, String code, String ip) throws Exception {
		return post("/api/app/auth/verify", "{\"phone\":\"" + phone + "\",\"code\":\"" + code + "\"}", ip, null);
	}

	static HttpResponse<String> me(String token, String ip) throws Exception {
		Map<String, String> h = new HashMap<>(Map.of("X-Origin-Verify", SiteFixture.ORIGIN_SECRET, "X-Forwarded-For", ip, "X-Ondolith-App-Key", key));
		if (token != null) {
			h.put("X-Ondolith-Session", token);
		}
		return http.get("/api/app/v1/me", h);
	}

	/** 붙잡힌 문자에서 인증번호를 읽는다. */
	static String received(String phone) throws Exception {
		String text = phones.next(phone, 10);
		assertThat(text).as("%s 로 문자가 오지 않았다", phone).isNotNull();
		Matcher m = CODE.matcher(text);
		assertThat(m.find()).as(text).isTrue();
		return m.group(1);
	}

	/** 등록된 번호로 인증번호를 받아 토큰을 얻는다. */
	static String login(String phone) throws Exception {
		assertThat(code(phone, ip()).statusCode()).isEqualTo(202);
		HttpResponse<String> r = verify(phone, received(phone), ip());
		assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
		return JSON.readTree(r.body()).get("token").asString();
	}

	/** 앞 작업이 모두 끝났다는 표시 — 발송 스레드는 하나다. */
	static void drain() throws Exception {
		String p = registered("w-drain");
		assertThat(code(p, ip()).statusCode()).isEqualTo(202);
		received(p);
	}

	static List<List<String>> rows(String sql, Object... params) throws Exception {
		try (var c = f.db(); var s = c.prepareStatement(sql)) {
			for (int i = 0; i < params.length; i++) {
				s.setObject(i + 1, params[i]);
			}
			List<List<String>> out = new ArrayList<>();
			try (ResultSet r = s.executeQuery()) {
				while (r.next()) {
					List<String> row = new ArrayList<>();
					for (int i = 1; i <= r.getMetaData().getColumnCount(); i++) {
						row.add(r.getString(i));
					}
					out.add(row);
				}
			}
			return out;
		}
	}

	static void unauthorized(HttpResponse<String> r, String detail) {
		assertThat(r.statusCode()).as(r.body()).isEqualTo(401);
		assertThat(r.headers().firstValue("Content-Type")).hasValueSatisfying(v -> assertThat(v).contains("problem+json"));
		assertThat(r.body()).contains(detail);
	}

	static List<HttpResponse<String>> together(int n, Callable<HttpResponse<String>> call) throws Exception {
		ExecutorService pool = Executors.newFixedThreadPool(n);
		CountDownLatch go = new CountDownLatch(1);
		try {
			List<Future<HttpResponse<String>>> futures = new ArrayList<>();
			for (int i = 0; i < n; i++) {
				futures.add(pool.submit(() -> {
					go.await();
					return call.call();
				}));
			}
			go.countDown();
			List<HttpResponse<String>> out = new ArrayList<>();
			for (Future<HttpResponse<String>> x : futures) {
				out.add(x.get(30, TimeUnit.SECONDS));
			}
			return out;
		}
		finally {
			pool.shutdownNow();
		}
	}

	static final class Movable extends Clock {

		volatile long millis;

		Movable(Instant at) {
			millis = at.toEpochMilli();
		}

		void plus(Duration d) {
			millis += d.toMillis();
		}

		@Override
		public ZoneId getZone() {
			return ZoneOffset.UTC;
		}

		@Override
		public Clock withZone(ZoneId zone) {
			return this;
		}

		@Override
		public Instant instant() {
			return Instant.ofEpochMilli(millis);
		}
	}

	// --- 응답: 번호와 관계없이 같다 ---

	@Test
	void 등록되지_않은_번호도_같은_202_이고_문자는_등록된_번호에만_간다() throws Exception {
		String stranger = phone();
		String worker = registered("w-same");
		HttpResponse<String> a = code(stranger, ip());
		HttpResponse<String> b = code(worker, ip());
		assertThat(a.statusCode()).isEqualTo(202);
		assertThat(a.body()).isEqualTo(b.body()).isEqualTo("{\"accepted\":true}");
		assertThat(a.headers().firstValue("Content-Type")).isEqualTo(b.headers().firstValue("Content-Type"));
		received(worker);
		// 모르는 번호도 응답 밖에서 Lookup 은 한 번 불렸고, 문자도 인증번호 행도 없다
		assertThat(phones.lookups.get(stranger)).hasValue(1);
		assertThat(phones.waiting(stranger)).isZero();
		assertThat(rows("SELECT phone FROM app_login_codes WHERE phone IN (?, ?)", stranger, worker)).containsExactly(List.of(worker));
	}

	@Test
	void Lookup_예외와_발송_실패도_202_이고_가린_번호로_작업_로그에만_남는다(CapturedOutput output) throws Exception {
		String broken = phone();
		phones.lookupFails.add(broken);
		String failing = registered("w-fail");
		phones.sendFails.add(failing);
		assertThat(code(broken, ip()).statusCode()).isEqualTo(202);
		assertThat(code(failing, ip()).statusCode()).isEqualTo(202);
		drain();
		List<List<String>> logs = rows("SELECT actor_user_id, actor_email, target_type, target_id, summary FROM operation_logs "
				+ "WHERE action = 'sms.failed' AND target_id IN (?, ?) ORDER BY created_at, id", Phones.mask(broken), Phones.mask(failing));
		assertThat(logs).hasSize(2);
		assertThat(logs).allSatisfy(l -> {
			assertThat(l.get(0)).isNull();
			assertThat(l.get(1)).isEmpty();
			assertThat(l.get(2)).isEqualTo("sms");
			assertThat(l.get(4)).startsWith("인증번호 문자를 보내지 못했습니다").doesNotContain(broken).doesNotContain(failing)
				.doesNotContainPattern("\\d{6}");
		});
		// 발송 실패 문구의 인증번호는 지운다
		assertThat(logs).filteredOn(l -> l.get(3).equals(Phones.mask(failing))).singleElement()
			.satisfies(l -> assertThat(l.get(4)).contains("******").contains(Phones.mask(failing)));
		assertThat(output.getAll()).doesNotContain(broken).doesNotContain(failing).contains(Phones.mask(failing));
	}

	@Test
	void 상한은_IP_시간_20_번호_10분_3_하루_10_이고_Lookup_보다_먼저다() throws Exception {
		Movable clock = new Movable(Instant.parse("2026-12-01T01:00:00Z"));
		login.clock(clock);
		try {
			// IP 시간 20
			String ip = ip();
			for (int i = 0; i < 20; i++) {
				assertThat(code(phone(), ip).statusCode()).as("%d", i).isEqualTo(202);
			}
			String blocked = phone();
			HttpResponse<String> r = code(blocked, ip);
			assertThat(r.statusCode()).isEqualTo(429);
			assertThat(r.headers().firstValue("Retry-After")).hasValue("600");
			assertThat(r.body()).contains(AppLoginController.TOO_MANY_CODES);
			// 번호 10분 3 — IP 를 바꿔도. 등록 여부와 관계없이 같은 자리에서 막힌다
			String worker = registered("w-limit");
			String stranger = phone();
			for (String p : List.of(worker, stranger)) {
				for (int i = 0; i < 3; i++) {
					assertThat(code(p, ip()).statusCode()).isEqualTo(202);
				}
				assertThat(code(p, ip()).statusCode()).isEqualTo(429);
			}
			// 번호 하루 10 — 10분 창을 넘겨 가며
			String day = phone();
			for (int round = 0; round < 3; round++) {
				for (int i = 0; i < 3; i++) {
					assertThat(code(day, ip()).statusCode()).as("%d-%d", round, i).isEqualTo(202);
				}
				clock.plus(Duration.ofMinutes(10));
			}
			assertThat(code(day, ip()).statusCode()).isEqualTo(202);
			assertThat(code(day, ip()).statusCode()).as("하루 11번째").isEqualTo(429);
			clock.plus(Duration.ofMinutes(10));
			assertThat(code(day, ip()).statusCode()).as("10분 창이 바뀌어도 하루 창은 남는다").isEqualTo(429);
			drain();
			// 막힌 요청은 Lookup 까지 가지 않았다
			assertThat(phones.lookups.get(blocked)).isNull();
			assertThat(phones.lookups.get(worker)).hasValue(3);
			assertThat(phones.lookups.get(stranger)).hasValue(3);
			assertThat(phones.lookups.get(day)).hasValue(10);
		}
		finally {
			login.clock(Clock.systemUTC());
		}
	}

	/**
	 * 응답 앞의 하루 상한기는 키로 가득 차면 열린다 — 미등록 번호 요청은 문자를 쓰지 않아 공짜로 채울 수 있고, 닫히면 문자 로그인 전체가 멈춘다. 번호별 하루 10통은
	 * 발송 쪽이 Lookup 이 대상을 돌려준 번호만 센다(닫힌 쪽). 응답은 등록 여부와 관계없이 같다.
	 */
	@Test
	void 하루_상한기가_가득_차도_등록_번호에_문자가_가고_10통에서_멈춘다(CapturedOutput output) throws Exception {
		Movable clock = new Movable(Instant.parse("2026-12-02T01:00:00Z"));
		login.clock(clock);
		queue.clock(clock);
		try {
			for (int i = 0; i < 10_000; i++) {
				login.daily.hit("filler:" + i, AppLoginController.CODES_PER_PHONE_DAY);
			}
			String p = registered("w-full-day");
			for (int round = 0; round < 4; round++) {
				for (int i = 0; i < AppLoginController.CODES_PER_PHONE_10M; i++) {
					HttpResponse<String> r = code(p, ip());
					assertThat(r.statusCode()).as("%d-%d %s", round, i, r.body()).isEqualTo(202);
				}
				clock.plus(Duration.ofMinutes(10));
			}
			drain();
			int got = 0;
			while (phones.next(p, 0) != null) {
				got++;
			}
			assertThat(got).isEqualTo(10);
			assertThat(phones.lookups.get(p)).hasValue(12);
			assertThat(output.getAll()).contains("하루 " + AppLoginController.CODES_PER_PHONE_DAY + "통").contains(Phones.mask(p)).doesNotContain(p);
		}
		finally {
			login.clock(Clock.systemUTC());
			queue.clock(Clock.systemUTC());
		}
	}

	/** 확인(verify)의 IP 상한기는 문자 요청 상한기와 따로다 — 미등록 번호로 가득 찬 문자 쪽이 확인을 막지 않는다. */
	@Test
	void 문자_상한기가_가득_차도_확인은_막히지_않는다() throws Exception {
		login.clock(new Movable(Instant.parse("2026-12-03T01:00:00Z")));
		try {
			for (int i = 0; i < 10_000; i++) {
				login.tenMinutes.hit("filler:" + i, AppLoginController.CODES_PER_PHONE_10M);
			}
			unauthorized(verify(phone(), "123456", ip()), WRONG);
		}
		finally {
			login.clock(Clock.systemUTC());
		}
	}

	@Test
	void 대기열이_차면_버리고_202(CapturedOutput output) throws Exception {
		String first = phone();
		CountDownLatch release = new CountDownLatch(1);
		phones.hold.put(first, release);
		try {
			assertThat(code(first, ip()).statusCode()).isEqualTo(202);
			assertThat(phones.entered.await(10, TimeUnit.SECONDS)).as("발송 스레드가 첫 요청을 잡았다").isTrue();
			String ip = ip();
			for (int i = 0; i < SmsQueue.CAPACITY; i++) {
				if (i % 20 == 19) {
					ip = ip();
				}
				assertThat(code(phone(), ip).statusCode()).isEqualTo(202);
			}
			String dropped = phone();
			assertThat(code(dropped, ip()).statusCode()).isEqualTo(202);
			assertThat(output.getAll()).contains("문자 대기열(50건)이 차서 인증번호 요청 하나를 버렸습니다").contains(Phones.mask(dropped));
			release.countDown();
			drain();
			assertThat(phones.lookups.get(dropped)).isNull();
		}
		finally {
			release.countDown();
			phones.hold.remove(first);
		}
	}

	// --- 인증번호 ---

	@Test
	void 인증번호는_6자리_한_번만_통하고_토큰과_함께_해시로만_저장한다() throws Exception {
		String p = registered("w-hash");
		assertThat(code(p, ip()).statusCode()).isEqualTo(202);
		String c = received(p);
		assertThat(rows("SELECT encode(code_hash, 'hex'), attempts, expires_at > now() + interval '4 minutes', expires_at <= now() + interval '5 minutes' "
				+ "FROM app_login_codes WHERE phone = ?", p))
			.containsExactly(List.of(java.util.HexFormat.of().formatHex(AppLoginCodes.hash(p, c)), "0", "t", "t"));
		HttpResponse<String> r = verify(p, c, ip());
		assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
		assertThat(r.headers().firstValue("Cache-Control")).hasValueSatisfying(v -> assertThat(v).contains("no-store"));
		JsonNode body = JSON.readTree(r.body());
		String token = body.get("token").asString();
		assertThat(java.util.Base64.getUrlDecoder().decode(token)).hasSize(32);
		assertThat(rows("SELECT expires_at > now() + interval '179 days' FROM app_sessions WHERE token_hash = ?", AppKeys.hash(token)))
			.containsExactly(List.of("t"));
		assertThat(body.get("expires_at").asString()).isNotEmpty();
		// 표에는 해시만 있다
		assertThat(rows("SELECT encode(token_hash, 'hex'), subject FROM app_sessions WHERE subject = 'w-hash'"))
			.containsExactly(List.of(java.util.HexFormat.of().formatHex(AppKeys.hash(token)), "w-hash"));
		assertThat(rows("SELECT phone FROM app_login_codes WHERE phone = ?", p)).as("맞히면 인증번호를 지운다").isEmpty();
		unauthorized(verify(p, c, ip()), WRONG);
		HttpResponse<String> who = me(token, ip());
		assertThat(who.statusCode()).as(who.body()).isEqualTo(200);
		assertThat(who.body()).contains("\"subject\":\"w-hash\"").contains("\"app\":\"login-app\"");
	}

	@Test
	void 틀린_입력은_다섯_번까지고_실패는_이유와_관계없이_같은_401() throws Exception {
		String five = registered("w-five");
		assertThat(code(five, ip()).statusCode()).isEqualTo(202);
		String c = received(five);
		String wrong = c.equals("000000") ? "000001" : "000000";
		List<String> bodies = new ArrayList<>();
		for (int i = 0; i < 5; i++) {
			HttpResponse<String> r = verify(five, wrong, ip());
			unauthorized(r, WRONG);
			bodies.add(r.body());
		}
		HttpResponse<String> afterFive = verify(five, c, ip());
		unauthorized(afterFive, WRONG);
		bodies.add(afterFive.body());
		// 넷까지 틀리고 다섯 번째에 맞히면 통한다
		String four = registered("w-four");
		assertThat(code(four, ip()).statusCode()).isEqualTo(202);
		String c4 = received(four);
		for (int i = 0; i < 4; i++) {
			unauthorized(verify(four, c4.equals("000000") ? "000001" : "000000", ip()), WRONG);
		}
		assertThat(verify(four, c4, ip()).statusCode()).isEqualTo(200);
		// 요청한 적 없음
		bodies.add(verify(phone(), "123456", ip()).body());
		// 5분이 지남
		String late = registered("w-late");
		assertThat(code(late, ip()).statusCode()).isEqualTo(202);
		String cl = received(late);
		f.sql("UPDATE app_login_codes SET expires_at = now() - interval '1 second' WHERE phone = ?", late);
		bodies.add(verify(late, cl, ip()).body());
		// 인증번호를 보낸 뒤 그만둠 — verify 의 Lookup 이 거절한다
		String quit = registered("w-quit");
		assertThat(code(quit, ip()).statusCode()).isEqualTo(202);
		String cq = received(quit);
		phones.subjects.remove(quit);
		bodies.add(verify(quit, cq, ip()).body());
		assertThat(rows("SELECT count(*) FROM app_sessions WHERE subject IN ('w-five', 'w-late', 'w-quit')")).containsExactly(List.of("0"));
		assertThat(bodies).hasSize(9).containsOnly(bodies.get(0));
	}

	/** 사이트 Lookup 의 오류 문구에 번호가 들어도 서버 로그에는 가린 번호만 간다(스펙 3.5·원문 scrubbed). 응답 본문에도 번호가 없다. */
	@Test
	void verify_때_Lookup_이_던지면_500_이고_번호는_로그에_없다(CapturedOutput output) throws Exception {
		String p = registered("w-verify-throw");
		assertThat(code(p, ip()).statusCode()).isEqualTo(202);
		String c = received(p);
		phones.lookupFails.add(p);
		HttpResponse<String> r = verify(p, c, ip());
		assertThat(r.statusCode()).as(r.body()).isEqualTo(500);
		assertThat(r.body()).doesNotContain(p);
		assertThat(output.getAll()).doesNotContain(p).contains(Phones.mask(p));
		assertThat(rows("SELECT count(*) FROM app_sessions WHERE subject = 'w-verify-throw'")).containsExactly(List.of("0"));
	}

	@Test
	void 동시에_보낸_추측도_다섯_번에서_멈춘다() throws Exception {
		String p = registered("w-race-guess");
		assertThat(code(p, ip()).statusCode()).isEqualTo(202);
		String c = received(p);
		String wrong = c.equals("000000") ? "000001" : "000000";
		String ip = ip();
		List<HttpResponse<String>> rs = together(12, () -> verify(p, wrong, ip));
		assertThat(rs).allSatisfy(r -> assertThat(r.statusCode()).isEqualTo(401));
		assertThat(rows("SELECT attempts FROM app_login_codes WHERE phone = ?", p)).containsExactly(List.of("5"));
		unauthorized(verify(p, c, ip()), WRONG);
	}

	@Test
	void 같은_인증번호를_동시에_확인해도_토큰은_하나다() throws Exception {
		String p = registered("w-race-token");
		assertThat(code(p, ip()).statusCode()).isEqualTo(202);
		String c = received(p);
		String ip = ip();
		List<HttpResponse<String>> rs = together(8, () -> verify(p, c, ip));
		assertThat(rs.stream().filter(r -> r.statusCode() == 200)).hasSize(1);
		assertThat(rs.stream().filter(r -> r.statusCode() == 401)).hasSize(7);
		assertThat(rows("SELECT count(*) FROM app_sessions WHERE subject = 'w-race-token'")).containsExactly(List.of("1"));
	}

	@Test
	void 확인은_같은_IP_에서_10분_30번까지다() throws Exception {
		String ip = ip();
		for (int i = 0; i < 30; i++) {
			assertThat(verify(phone(), "123456", ip).statusCode()).as("%d", i).isEqualTo(401);
		}
		HttpResponse<String> r = verify(phone(), "123456", ip);
		assertThat(r.statusCode()).isEqualTo(429);
		assertThat(r.headers().firstValue("Retry-After")).isPresent();
		assertThat(verify(phone(), "123456", ip()).statusCode()).isEqualTo(401);
	}

	@Test
	void 휴대폰_번호가_아니면_400() throws Exception {
		for (String body : List.of("{\"phone\":\"02-123-4567\"}", "{}", "{\"phone\":\"010-0000-00x1\"}", "not json")) {
			HttpResponse<String> r = post("/api/app/auth/code", body, ip(), null);
			assertThat(r.statusCode()).as(body).isEqualTo(400);
		}
		assertThat(post("/api/app/auth/verify", "{\"code\":\"123456\"}", ip(), null).statusCode()).isEqualTo(400);
	}

	/** 사이트가 PhoneLookup 을 주지 않았으면 키를 확인한 뒤 404 다(원문 P-909). 그 실행 파일을 띄우지 않고 처리기를 바로 부른다. */
	@Test
	void PhoneLookup_이_없으면_404() {
		StaticListableBeanFactory none = new StaticListableBeanFactory();
		none.addBean("ext", new SiteExtension(List.of()));
		AppLoginController bare = new AppLoginController(none.getBeanProvider(SiteExtension.class), null, null, null);
		assertThatThrownBy(() -> bare.requestLoginCode(new AppLoginController.PhoneInput("01000000000"), null))
			.isInstanceOfSatisfying(Refused.class, e -> assertThat(e.status()).isEqualTo(HttpStatus.NOT_FOUND));
		assertThatThrownBy(() -> bare.verifyLoginCode(new AppLoginController.LoginCodeInput("01000000000", "123456"), null))
			.isInstanceOfSatisfying(Refused.class, e -> assertThat(e.status()).isEqualTo(HttpStatus.NOT_FOUND));
		assertThatThrownBy(() -> bare.logoutAppSession(null))
			.isInstanceOfSatisfying(Refused.class, e -> assertThat(e.status()).isEqualTo(HttpStatus.NOT_FOUND));
	}

	// --- 토큰 ---

	@Test
	void 토큰_없음_모름_만료_끊김_로그아웃은_401_이고_APP_처리기는_그대로다() throws Exception {
		unauthorized(me(null, ip()), "로그인이 필요합니다");
		unauthorized(me("not-a-real-token-" + "x".repeat(26), ip()), "로그인이 필요합니다");
		// 앱 키가 없으면 토큰이 있어도 키 거절(401)이다
		String t = login(registered("w-token"));
		HttpResponse<String> noKey = http.get("/api/app/v1/me", Map.of("X-Origin-Verify", SiteFixture.ORIGIN_SECRET, "X-Forwarded-For", ip(),
				"X-Ondolith-Session", t));
		unauthorized(noKey, "앱 키가 없거나 맞지 않습니다");
		assertThat(me(t, ip()).statusCode()).isEqualTo(200);
		// APP 처리기는 모르는 토큰 머리글이 붙어도 그대로 열린다
		assertThat(http.get("/api/app/v1/notes", Map.of("X-Origin-Verify", SiteFixture.ORIGIN_SECRET, "X-Forwarded-For", ip(),
				"X-Ondolith-App-Key", key, "X-Ondolith-Session", "nope")).statusCode()).isEqualTo(200);
		// 만료
		f.sql("UPDATE app_sessions SET expires_at = now() - interval '1 second' WHERE token_hash = ?", AppKeys.hash(t));
		unauthorized(me(t, ip()), "로그인이 필요합니다");
		// 끊김: 사이트가 AppSessions.endAll 을 부른다
		String a = login(registered("w-end"));
		String b = login(registered("w-end"));
		assertThat(f.ctx.getBean(AppSessions.class).endAll("w-end")).isEqualTo(2);
		unauthorized(me(a, ip()), "로그인이 필요합니다");
		unauthorized(me(b, ip()), "로그인이 필요합니다");
		// 로그아웃: 그 토큰만 끊는다. 없거나 모르는 토큰도 204
		String out = login(registered("w-out"));
		String stay = login(registered("w-out"));
		assertThat(post("/api/app/auth/logout", "", ip(), out).statusCode()).isEqualTo(204);
		unauthorized(me(out, ip()), "로그인이 필요합니다");
		assertThat(me(stay, ip()).statusCode()).isEqualTo(200);
		assertThat(post("/api/app/auth/logout", "", ip(), null).statusCode()).isEqualTo(204);
		assertThat(post("/api/app/auth/logout", "", ip(), "nope").statusCode()).isEqualTo(204);
	}

	@Test
	void 쓰는_동안_1분에_한_번_늘리고_끝난_토큰은_늘리지_않는다() throws Exception {
		String t = login(registered("w-touch"));
		byte[] h = AppKeys.hash(t);
		f.sql("UPDATE app_sessions SET last_used_at = now() - interval '30 seconds', expires_at = now() + interval '1 day' WHERE token_hash = ?", h);
		assertThat(me(t, ip()).statusCode()).isEqualTo(200);
		assertThat(rows("SELECT expires_at < now() + interval '2 days', last_used_at < now() - interval '20 seconds' FROM app_sessions WHERE token_hash = ?", h))
			.as("1분 안에는 고치지 않는다").containsExactly(List.of("t", "t"));
		f.sql("UPDATE app_sessions SET last_used_at = now() - interval '2 minutes' WHERE token_hash = ?", h);
		assertThat(me(t, ip()).statusCode()).isEqualTo(200);
		assertThat(rows("SELECT expires_at > now() + interval '179 days', last_used_at > now() - interval '20 seconds' FROM app_sessions WHERE token_hash = ?", h))
			.as("지금 + 180일").containsExactly(List.of("t", "t"));
		// 끝난 토큰은 쓰려 해도 늘리지 않는다 — 조회와 고치기 모두
		f.sql("UPDATE app_sessions SET expires_at = now() - interval '1 second', last_used_at = NULL WHERE token_hash = ?", h);
		unauthorized(me(t, ip()), "로그인이 필요합니다");
		assertThat(f.ctx.getBean(AppSessionStore.class).touch(h)).isZero();
		assertThat(rows("SELECT expires_at < now(), last_used_at IS NULL FROM app_sessions WHERE token_hash = ?", h)).containsExactly(List.of("t", "t"));
	}

	// --- 로그 ---

	@Test
	void 출력과_작업_로그에_인증번호_토큰_번호_원문이_없다(CapturedOutput output) throws Exception {
		String p = registered("w-log");
		assertThat(code(p, ip()).statusCode()).isEqualTo(202);
		String c = received(p);
		HttpResponse<String> r = verify(p, c, ip());
		String token = JSON.readTree(r.body()).get("token").asString();
		me(token, ip());
		post("/api/app/auth/logout", "", ip(), token);
		String failing = registered("w-log-fail");
		phones.sendFails.add(failing);
		code(failing, ip());
		drain();
		assertThat(output.getAll()).doesNotContain(c).doesNotContain(token).doesNotContain(p).doesNotContain(failing);
		assertThat(rows("SELECT coalesce(target_id, '') || ' ' || summary FROM operation_logs WHERE action LIKE 'sms.%'"))
			.allSatisfy(l -> assertThat(l.get(0)).doesNotContain(c).doesNotContain(token).doesNotContain(p).doesNotContain(failing));
	}
}
