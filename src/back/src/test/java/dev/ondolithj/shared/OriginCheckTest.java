package dev.ondolithj.shared;

import static dev.ondolithj.auth.AuthFixture.PASSWORD;
import static dev.ondolithj.auth.AuthFixture.loginBody;
import static org.assertj.core.api.Assertions.assertThat;

import dev.ondolithj.auth.AuthFixture;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/** 믿을 프록시·원본 확인(4-A 스펙 PA-1~7, P4A-1~14). 시험의 비밀 값은 가짜 글자다. */
class OriginCheckTest {

	static final String SECRET = "not-a-real-origin-secret-0000000000";

	static final AtomicInteger SEQ = new AtomicInteger();

	static String email() {
		return "origin" + SEQ.incrementAndGet() + "@ondolith.test";
	}

	/** 관리자를 만들어 headers 로 로그인하고(204) 그 로그인 작업 로그의 host(ip) — ClientIp.of 의 값이다. */
	static String adminLoginIp(AuthFixture f, Map<String, String> headers) throws Exception {
		String email = email();
		UUID id = f.user(email, "admin");
		HttpResponse<String> r = f.http().post("/api/auth/login", loginBody(email, PASSWORD), headers);
		assertThat(r.statusCode()).as(r.body()).isEqualTo(204);
		try (Connection c = f.db();
				PreparedStatement s = c
					.prepareStatement("SELECT host(ip) FROM operation_logs WHERE action = 'auth.login' AND actor_user_id = ?")) {
			s.setObject(1, id);
			try (ResultSet rs = s.executeQuery()) {
				assertThat(rs.next()).isTrue();
				return rs.getString(1);
			}
		}
	}

	/** PA-7: 클라우드 플랫폼을 감지해도 forwarded 처리가 켜지지 않는다. */
	@Test
	void P4A_5_kubernetes_로_띄워도_설정이_없으면_XFF_를_무시한다() throws Exception {
		try (AuthFixture f = new AuthFixture().start(false, "--spring.main.cloud-platform=kubernetes")) {
			assertThat(adminLoginIp(f, Map.of("X-Forwarded-For", "203.0.113.66, 198.51.100.7"))).isEqualTo("127.0.0.1");
		}
	}
}
