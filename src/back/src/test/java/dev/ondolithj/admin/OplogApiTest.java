package dev.ondolithj.admin;

import static org.assertj.core.api.Assertions.assertThat;

import dev.ondolithj.TestHttp;
import dev.ondolithj.auth.AuthFixture;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.AopTestUtils;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** A-601 GET /api/admin/oplog(1-B1 스펙 5절·8절). operation_logs 는 비울 수 없으니 있는 행을 먼저 세고 채운다. */
class OplogApiTest {

	static final AtomicInteger SEQ = new AtomicInteger();

	static final JsonMapper json = JsonMapper.builder().build();

	static AuthFixture f;

	@BeforeAll
	static void start() throws Exception {
		f = new AuthFixture();
		// 질의 수를 세려고 pg_stat_statements 를 올린다(postgres:18-alpine 에 들어 있다, 2026-11-21 확인)
		f.pg.withCommand("postgres", "-c", "fsync=off", "-c", "shared_preload_libraries=pg_stat_statements");
		f.start(false);
		f.sql("CREATE EXTENSION pg_stat_statements");
	}

	@AfterAll
	static void stop() {
		f.close();
	}

	static String email() {
		return "oplog" + SEQ.incrementAndGet() + "@ondolith.test";
	}

	static TestHttp as(String email, String... roles) throws Exception {
		f.user(email, roles);
		return f.loginAs(email);
	}

	static long one(String sql) throws SQLException {
		try (Connection c = f.db(); ResultSet r = c.createStatement().executeQuery(sql)) {
			r.next();
			return r.getLong(1);
		}
	}

	/** 앱이 operation_logs 에 보낸 질의 수(이 시험의 통계 질의는 뺀다). */
	static long calls() throws SQLException {
		return one("SELECT coalesce(sum(calls), 0) FROM pg_stat_statements "
				+ "WHERE query ILIKE '%operation_logs%' AND query NOT ILIKE '%pg_stat_statements%'");
	}

	@Test
	void 운영자는_200_편집자는_403() throws Exception {
		assertThat(as(email(), "operator").get("/api/admin/oplog").statusCode()).isEqualTo(200);
		assertThat(as(email(), "editor").get("/api/admin/oplog").statusCode()).isEqualTo(403);
	}

	@Test
	void 쪽마다_100행_최신이_먼저_질의는_행_수와_관계없이_둘() throws Exception {
		String email = email();
		TestHttp http = as(email, "operator");

		long before = calls();
		HttpResponse<String> few = http.get("/api/admin/oplog?page=1");
		long fewCalls = calls() - before;
		assertThat(few.statusCode()).isEqualTo(200);
		// 채운 행은 미래 시각이라 로그인 행이 뒤로 밀린다 — ip 는 채우기 전에 본다
		JsonNode login = null;
		for (JsonNode it : json.readTree(few.body()).get("items")) {
			if (it.get("action").asString().equals("auth.login") && it.get("actor_email").asString().equals(email)) {
				login = it;
			}
		}
		assertThat(login).isNotNull();
		assertThat(login.get("ip").asString()).isEqualTo("127.0.0.1");

		long existing = one("SELECT count(*) FROM operation_logs");
		assertThat(existing).isBetween(1L, 100L);
		f.sql("""
				INSERT INTO operation_logs (action, target_type, summary, created_at)
				SELECT 'test.fill', 'test', 'n' || g, now() + g * interval '1 millisecond' FROM generate_series(1, ?) g""",
				(int) (101 - existing));

		before = calls();
		HttpResponse<String> r1 = http.get("/api/admin/oplog?page=1");
		long manyCalls = calls() - before;
		assertThat(fewCalls).isEqualTo(2);
		assertThat(manyCalls).isEqualTo(2);

		JsonNode p1 = json.readTree(r1.body());
		assertThat(p1.get("total").asLong()).isEqualTo(101);
		assertThat(p1.get("page").asInt()).isEqualTo(1);
		assertThat(p1.get("page_size").asInt()).isEqualTo(100);
		List<OffsetDateTime> times = new ArrayList<>();
		p1.get("items").forEach(it -> times.add(OffsetDateTime.parse(it.get("created_at").asString())));
		assertThat(times).hasSize(100).isSortedAccordingTo(Comparator.reverseOrder());

		JsonNode p2 = json.readTree(http.get("/api/admin/oplog?page=2").body());
		assertThat(p2.get("items")).hasSize(1);
		try (Connection c = f.db(); ResultSet r = c.createStatement()
			.executeQuery("SELECT id::text FROM operation_logs ORDER BY created_at, id LIMIT 1")) {
			r.next();
			assertThat(p2.at("/items/0/id").asString()).isEqualTo(r.getString(1));
		}
		assertThat(json.readTree(http.get("/api/admin/oplog?page=3").body()).get("items")).isEmpty();
	}

	@Test
	void 쪽_번호_검사() throws Exception {
		TestHttp http = as(email(), "operator");
		HttpResponse<String> zero = http.get("/api/admin/oplog?page=0");
		assertThat(zero.statusCode()).isEqualTo(422);
		assertThat(json.readTree(zero.body()).at("/errors/page").isString()).isTrue();

		HttpResponse<String> max = http.get("/api/admin/oplog?page=2147483647");
		assertThat(max.statusCode()).isEqualTo(200);
		assertThat(json.readTree(max.body()).get("items")).isEmpty();

		for (String bad : new String[] { "abc", "2147483648" }) {
			HttpResponse<String> r = http.get("/api/admin/oplog?page=" + bad);
			assertThat(r.statusCode()).as(bad).isEqualTo(400);
			// 처리하지 못한 예외(500)가 아니라 Spring 기본 처리기의 Problem Details
			assertThat(r.headers().firstValue("Content-Type")).as(bad).hasValue("application/problem+json");
			assertThat(json.readTree(r.body()).get("status").asInt()).as(bad).isEqualTo(400);
		}
	}

	// ── 기간(3-F 스펙 PF-18, P3F-13·14) ─────────────────────────────────────────────
	// 작업 로그는 지울 수 없고 오늘(시험 날) 행이 쌓인다 — 경계·합계 시험은 오늘과 겹치지 않는 날짜 창을 쓴다. 넣는 행은 100 을 넘기지 않는다
	// (「쪽마다_100행…」 이 기존 행 수 100 이하를 가정한다)

	static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

	static OplogController controller() {
		return AopTestUtils.getUltimateTargetObject(f.ctx.getBean(OplogController.class));
	}

	/** 표지(summary) 행 하나를 created_at 에(서울 글자). */
	static void mark(String summary, String kst) throws SQLException {
		f.sql("INSERT INTO operation_logs (action, target_type, summary, created_at) VALUES ('test.p3f', 'test', ?, ?)", summary,
				OffsetDateTime.parse(kst + "+09:00"));
	}

	static List<String> summaries(JsonNode page) {
		List<String> out = new ArrayList<>();
		page.get("items").forEach(it -> out.add(it.get("summary").asString()));
		return out;
	}

	@Test
	void GAP_34_기본_시계의_zone_은_시스템_시간대() {
		assertThat(controller().clock.getZone()).isEqualTo(ZoneId.systemDefault());
	}

	@Test
	void P3F_13_서울_시계면_하루_경계는_가운데_둘이고_total_도_그_둘() throws Exception {
		OplogController c = controller();
		Clock saved = c.clock;
		c.clock = Clock.fixed(Instant.parse("2026-12-20T03:00:00Z"), SEOUL);
		try {
			TestHttp http = as(email(), "operator");
			mark("p3f-b1", "2026-11-12T23:59:59");
			mark("p3f-b2", "2026-11-13T00:00:00");
			mark("p3f-b3", "2026-11-13T23:59:59");
			mark("p3f-b4", "2026-11-14T00:00:00");
			JsonNode day = json.readTree(http.get("/api/admin/oplog?from=2026-11-13&to=2026-11-13").body());
			assertThat(summaries(day)).containsExactly("p3f-b3", "p3f-b2");
			assertThat(day.get("total").asLong()).isEqualTo(2);
			assertThat(List.of(day.get("from").asString(), day.get("to").asString())).containsExactly("2026-11-13", "2026-11-13");
		}
		finally {
			c.clock = saved;
		}
	}

	@Test
	void 기간을_걸면_total_은_기간_안의_행_수이고_쪽은_그_안에서_나눈다() throws Exception {
		OplogController c = controller();
		Clock saved = c.clock;
		c.clock = Clock.fixed(Instant.parse("2026-12-20T03:00:00Z"), SEOUL);
		try {
			TestHttp http = as(email(), "operator");
			mark("p3f-t0", "2019-02-28T23:59:59");
			mark("p3f-t1", "2019-03-01T00:00:00");
			mark("p3f-t2", "2019-03-01T12:00:00");
			mark("p3f-t3", "2019-03-02T23:59:59");
			mark("p3f-t4", "2019-03-03T00:00:00");
			JsonNode p1 = json.readTree(http.get("/api/admin/oplog?from=2019-03-01&to=2019-03-02").body());
			assertThat(summaries(p1)).containsExactly("p3f-t3", "p3f-t2", "p3f-t1");
			assertThat(p1.get("total").asLong()).isEqualTo(3);
			JsonNode p2 = json.readTree(http.get("/api/admin/oplog?from=2019-03-01&to=2019-03-02&page=2").body());
			assertThat(p2.get("items")).isEmpty();
			assertThat(p2.get("total").asLong()).isEqualTo(3);
			// 기간이 없으면 합계는 전체(빈 기간은 지금과 같다)
			JsonNode all = json.readTree(http.get("/api/admin/oplog").body());
			assertThat(all.get("total").asLong()).isEqualTo(one("SELECT count(*) FROM operation_logs"));
			assertThat(List.of(all.get("from").isNull(), all.get("to").isNull())).containsExactly(true, true);
			for (String bad : List.of("from=x", "to=2019-02-30", "from=2019-03-02&to=2019-03-01")) {
				HttpResponse<String> r = http.get("/api/admin/oplog?" + bad);
				assertThat(r.statusCode()).as(bad).isEqualTo(422);
				assertThat(json.readTree(r.body()).get("errors").propertyNames()).as(bad).hasSize(1);
			}
		}
		finally {
			c.clock = saved;
		}
	}
}
