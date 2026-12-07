package dev.ondolithj;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.InputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.sql.DriverManager;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

class TestPostgresTest {

	/** 127.0.0.1 의 빈 포트에서 한 번 받아 reply 를 보내고(null 이면 답 없이 끊고) 닫는 서버. 열린 포트를 돌려준다. */
	private static int serveOnce(Integer reply) throws Exception {
		ServerSocket ss = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"));
		Thread t = new Thread(() -> {
			try (ss; Socket c = ss.accept()) {
				InputStream in = c.getInputStream();
				in.readNBytes(8);
				if (reply != null) {
					c.getOutputStream().write(reply);
					c.getOutputStream().flush();
				}
			}
			catch (Exception ignore) {
			}
		});
		t.setDaemon(true);
		t.start();
		return ss.getLocalPort();
	}

	@Test
	void HTTP_서버처럼_H_로_답하면_가려진_것으로_본다() throws Exception {
		assertThat(TestPostgres.shadowed("127.0.0.1", serveOnce((int) 'H'))).isTrue();
	}

	@Test
	void N_S_E_로_답하면_가려진_것이_아니다() throws Exception {
		for (char c : new char[] { 'N', 'S', 'E' }) {
			assertThat(TestPostgres.shadowed("127.0.0.1", serveOnce((int) c))).as("응답 %s", c).isFalse();
		}
	}

	@Test
	void 답_없이_끊기거나_접속이_안_되면_가려진_것으로_보지_않는다() throws Exception {
		assertThat(TestPostgres.shadowed("127.0.0.1", serveOnce(null))).as("EOF").isFalse();
		int closed;
		try (ServerSocket ss = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
			closed = ss.getLocalPort();
		}
		assertThat(TestPostgres.shadowed("127.0.0.1", closed)).as("접속 거부").isFalse();
	}

	@Test
	void 가려지면_새_컨테이너_새_포트로_다시_띄우고_그_연결이_된다() throws Exception {
		List<Integer> ports = new ArrayList<>();
		AtomicInteger calls = new AtomicInteger();
		TestPostgres pg = new TestPostgres("postgres:18-alpine", (host, port) -> {
			ports.add(port);
			return calls.incrementAndGet() == 1;
		});
		try {
			pg.start();
			assertThat(pg.starts).isEqualTo(2);
			assertThat(ports).hasSize(2);
			assertThat(ports.get(1)).as("새 컨테이너는 새 포트").isNotEqualTo(ports.get(0));
			try (var c = DriverManager.getConnection(pg.getJdbcUrl(), pg.getUsername(), pg.getPassword())) {
				assertThat(c.isValid(5)).isTrue();
			}
		}
		finally {
			pg.stop();
		}
	}

	@Test
	void 세_번_다_가려지면_크게_실패하고_컨테이너를_남기지_않는다() {
		TestPostgres pg = new TestPostgres("postgres:18-alpine", (host, port) -> true);
		assertThatThrownBy(pg::start).isInstanceOf(IllegalStateException.class).hasMessageContaining("가려");
		assertThat(pg.starts).isEqualTo(TestPostgres.ATTEMPTS);
		assertThat(pg.isRunning()).isFalse();
	}

}
