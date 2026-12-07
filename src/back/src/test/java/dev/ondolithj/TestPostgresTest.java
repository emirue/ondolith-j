package dev.ondolithj;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.DriverManager;

import org.junit.jupiter.api.Test;

import com.github.dockerjava.api.model.ExposedPort;

class TestPostgresTest {

	/**
	 * macOS Docker Desktop 은 게시 포트를 0.0.0.0:P 로만 열면 다른 프로세스가 같은 번호를 127.0.0.1 에 SO_REUSEADDR 로 열어 127.0.0.1:P
	 * 연결을 가로챌 수 있다(pgjdbc 가 08P01 로 실패). 도커가 127.0.0.1:P 를 직접 열면 둘째는 열 수 없고, 도커는 이미 열린 번호를 피한다
	 * (결정 문서 「Flyway 접속 오류(08P01)의 원인과 수정」).
	 */
	@Test
	void 게시_포트는_127_0_0_1_에만_걸리고_그_포트로_접속된다() throws Exception {
		TestPostgres pg = new TestPostgres("postgres:18-alpine");
		try {
			pg.start();
			var bindings = pg.getContainerInfo().getNetworkSettings().getPorts().getBindings().get(new ExposedPort(5432));
			assertThat(bindings).hasSize(1);
			assertThat(bindings[0].getHostIp()).isEqualTo("127.0.0.1");
			try (var c = DriverManager.getConnection(pg.getJdbcUrl(), pg.getUsername(), pg.getPassword())) {
				assertThat(c.isValid(5)).isTrue();
			}
		}
		finally {
			pg.stop();
		}
	}

}
