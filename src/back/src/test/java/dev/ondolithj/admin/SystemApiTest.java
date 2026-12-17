package dev.ondolithj.admin;

import static org.assertj.core.api.Assertions.assertThat;

import dev.ondolithj.TestHttp;
import dev.ondolithj.auth.AuthFixture;
import java.net.http.HttpResponse;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.info.BuildProperties;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** A-602 GET /api/admin/system(1-B1 스펙 5절·8절). */
class SystemApiTest {

	static final AtomicInteger SEQ = new AtomicInteger();

	static final JsonMapper json = JsonMapper.builder().build();

	static AuthFixture f;

	@BeforeAll
	static void start() throws Exception {
		f = new AuthFixture().start(false);
	}

	@AfterAll
	static void stop() {
		f.close();
	}

	static TestHttp as(String... roles) throws Exception {
		String email = "system" + SEQ.incrementAndGet() + "@ondolith.test";
		f.user(email, roles);
		return f.loginAs(email);
	}

	@Test
	void 운영자는_200_편집자는_403() throws Exception {
		assertThat(as("operator").get("/api/admin/system").statusCode()).isEqualTo(200);
		assertThat(as("editor").get("/api/admin/system").statusCode()).isEqualTo(403);
	}

	@Test
	void 버전_적용_목록_대기_수_DB_판() throws Exception {
		JsonNode s = json.readTree(as("operator").get("/api/admin/system").body());
		// 4-D1(PD-13, U8 (나) — 사용자 확인 전): 헬스는 판을 싣지 않는다. jar 판은 build-info 값이고, 껍데기 주소가 없는 사이트라 shell 은 null 이다
		BuildProperties b = f.ctx.getBeanProvider(BuildProperties.class).getIfAvailable();
		assertThat(s.get("version").asString()).isEqualTo(b == null ? "dev" : b.getVersion());
		assertThat(s.get("shell").isNull()).isTrue();
		List<String> versions = new ArrayList<>();
		for (JsonNode m : s.get("migrations")) {
			versions.add(m.get("version").asString());
			assertThat(m.get("success").asBoolean()).isTrue();
			assertThat(m.get("description").asString()).isNotBlank();
			OffsetDateTime.parse(m.get("installed_on").asString());
		}
		assertThat(versions).containsExactly("1", "2", "3", "4", "5", "6", "7", "8", "9", "10", "11", "12", "13", "14", "15", "16", "17", "18", "19", "20", "21", "22", "23", "24", "25", "26", "27", "28", "29", "30", "31", "32", "33", "34", "35", "36");
		assertThat(s.get("pending_count").asInt()).isZero();
		assertThat(s.at("/database/server_version").asString()).isNotBlank();
		// 사이트 확장이 없는 실행 파일이라 사이트 칸은 null 이다(사이트 확장 스펙 PR2)
		assertThat(s.has("site")).isTrue();
		assertThat(s.get("site").isNull()).isTrue();
	}

	@Test
	void 본문에_DSN_호스트_포트_DB_계정_비밀번호가_없다() throws Exception {
		HttpResponse<String> r = as("operator").get("/api/admin/system");
		assertThat(r.statusCode()).isEqualTo(200);
		assertThat(r.body()).doesNotContain(f.pg.getJdbcUrl())
			.doesNotContain("jdbc:")
			.doesNotContain(f.pg.getHost() + ":" + f.pg.getMappedPort(5432))
			.doesNotContain(f.pg.getUsername())
			.doesNotContain(f.pg.getPassword())
			.doesNotContain("installed_by");
	}
}
