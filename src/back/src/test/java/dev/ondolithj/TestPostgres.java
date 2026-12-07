package dev.ondolithj;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * 시험용 postgres. macOS 의 Docker Desktop 은 게시 포트를 0.0.0.0:P 로 열고, 다른 프로세스가 같은 번호를 127.0.0.1 에만(SO_REUSEADDR)
 * 열면 127.0.0.1:P 연결은 그 프로세스로 간다 — 그 프로세스가 HTTP 서버면 pgjdbc 가 SSL 협상에서 08P01 로 실패한다.
 * Testcontainers 는 호스트 쪽 연결을 확인하지 않아 이를 모른다. 그래서 시작 뒤 게시 포트가 정말 PostgreSQL 인지 확인하고,
 * 가려졌으면 새 컨테이너(새 포트)로 다시 띄운다. 다른 실패는 가리지 않는다(EOF·접속 실패는 「가려짐」이 아니다).
 */
public class TestPostgres extends PostgreSQLContainer {

	private static final Logger LOG = LoggerFactory.getLogger(TestPostgres.class);

	static final int ATTEMPTS = 3;

	private static final byte[] SSL_REQUEST = { 0, 0, 0, 8, 4, (byte) 0xd2, 0x16, 0x2f };

	/** 시험이 가려짐 판정을 바꿔 끼우는 자리. */
	interface Probe {

		boolean shadowed(String host, int port);

	}

	private final Probe probe;

	/** 이 인스턴스가 container 를 시작한 횟수(시험이 본다). */
	int starts;

	public TestPostgres(String image) {
		this(image, TestPostgres::shadowed);
	}

	TestPostgres(String image, Probe probe) {
		super(image);
		this.probe = probe;
	}

	/**
	 * SSLRequest 에 대한 첫 응답 바이트가 N·S·E(pgjdbc 가 받아들이는 값)가 아니면 true. 응답 없이 끊김·접속 실패는 false.
	 */
	static boolean shadowed(String host, int port) {
		try (Socket s = new Socket()) {
			s.connect(new InetSocketAddress(host, port), 5000);
			s.setSoTimeout(5000);
			s.getOutputStream().write(SSL_REQUEST);
			s.getOutputStream().flush();
			int b = s.getInputStream().read();
			return b >= 0 && b != 'N' && b != 'S' && b != 'E';
		}
		catch (IOException e) {
			return false;
		}
	}

	@Override
	public void start() {
		for (int attempt = 1;; attempt++) {
			super.start();
			starts++;
			if (!probe.shadowed(getHost(), getFirstMappedPort())) {
				return;
			}
			LOG.warn("게시 포트 {} 가 다른 프로세스에 가려졌다 — 새 컨테이너로 다시 띄운다({}/{})", getFirstMappedPort(), attempt, ATTEMPTS);
			stop();
			if (attempt == ATTEMPTS) {
				throw new IllegalStateException("게시 포트가 " + ATTEMPTS + "번 모두 다른 프로세스에 가려졌다");
			}
		}
	}

}
