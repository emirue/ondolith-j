package dev.ondolithj;

import java.util.List;

import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * 시험용 postgres. 게시 포트를 127.0.0.1 로만 연다(기본은 0.0.0.0 과 ::).
 * 기본 게시에서는 macOS Docker Desktop 이 0.0.0.0:P 만 잡아서, 다른 프로세스가 같은 번호를 127.0.0.1 에 SO_REUSEADDR 로 열면
 * 127.0.0.1:P 연결이 그 프로세스로 가고(HTTP 서버면 pgjdbc 의 SSL 협상이 08P01 로 실패) 도커는 이를 알지 못한다.
 * 도커가 127.0.0.1:P 를 직접 열면 같은 번호를 또 열 수 없고, 도커는 이미 열린 번호를 피해 고른다
 * (결정 문서 「Flyway 접속 오류(08P01)의 원인과 수정」).
 */
public class TestPostgres extends PostgreSQLContainer {

	public TestPostgres(String image) {
		super(image);
		setPortBindings(List.of("127.0.0.1::5432"));
	}

}
