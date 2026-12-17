package dev.ondolithj.auth;

import static org.assertj.core.api.Assertions.assertThat;

import dev.ondolithj.Launcher;
import dev.ondolithj.TestHttp;
import dev.ondolithj.TestShop;
import dev.ondolithj.config.ConfigFile;
import dev.ondolithj.mail.MailQueue;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.session.Session;
import org.springframework.session.SessionRepository;
import dev.ondolithj.TestPostgres;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.json.JsonMapper;

/** 인증 시험 공통: 운영 컨텍스트 하나와 그 DB 에 계정을 만드는 도우미. 비밀번호는 누가 봐도 가짜다. */
public final class AuthFixture implements AutoCloseable {

	public static final String PASSWORD = "login-pass-4b2e";

	// 기본 계정·비밀번호 test 는 시험 이메일(…@ondolith.test)에 들어 있어 「DB 계정·비밀번호 없음」 단언이 거짓 실패한다
	public final PostgreSQLContainer pg;

	/** 같은 컨테이너 안의 다른 database(사이트 시험 — SiteFixture). null 이면 컨테이너 기본 database 이고 close 가 컨테이너를 멈춘다. */
	private final String database;

	/** 사이트 모듈(사이트 확장 스펙 2.4). null 이면 코어만 — start 전에 정한다. */
	public Class<?> site;

	public ConfigurableApplicationContext ctx;

	/** startWith 가 만든 설정 파일 값. */
	public ConfigFile config;

	/** 설정 파일의 upload.dir(startWith 가 만든 임시 폴더 아래 u — 처음에는 없다). */
	public Path uploads;

	private final BCryptPasswordEncoder bcrypt = new BCryptPasswordEncoder();

	public AuthFixture() {
		this(new TestPostgres("postgres:18-alpine").withUsername("fixture_owner").withPassword("pg-pass-2b7e"), null);
	}

	public AuthFixture(PostgreSQLContainer pg, String database) {
		this.pg = pg;
		this.database = database;
	}

	/** 이 고정물의 database 주소. */
	public String jdbcUrl() {
		return database == null ? pg.getJdbcUrl() : pg.getJdbcUrl().replaceFirst("/[^/?]+(\\?|$)", "/" + database + "$1");
	}

	/** 횟수 제한을 보지 않는 시험용: 한도를 크게 준다(같은 계정으로 1분에 여러 번 로그인한다). extra 는 그 뒤에 붙인다. */
	public AuthFixture start(boolean secureCookies, String... extra) throws Exception {
		List<String> args = new ArrayList<>(List.of("--ondolithj.rate-limit.login-ip=100000",
				"--ondolithj.rate-limit.login-account=100000", "--ondolithj.rate-limit.admin-ip=100000",
				"--ondolithj.rate-limit.cart-guest-ip=100000", "--ondolithj.rate-limit.cart-anon-ip=100000",
				"--ondolithj.rate-limit.order-guest-ip=100000", "--ondolithj.rate-limit.order-member=100000",
				"--ondolithj.rate-limit.payment-order=100000", "--ondolithj.rate-limit.payment-verify-per-hour=100000",
				"--ondolithj.rate-limit.payment-reconcile=100000", "--ondolithj.rate-limit.guest-lookup-ip=100000",
				"--ondolithj.rate-limit.guest-lookup-order-per-hour=100000", "--ondolithj.rate-limit.public-read-ip=100000",
				"--ondolithj.rate-limit.post-ip=100000", "--ondolithj.rate-limit.upload-ip-per-hour=100000",
				"--ondolithj.rate-limit.social-ip=100000"));
		args.addAll(List.of(extra));
		return startWith(secureCookies, args.toArray(String[]::new));
	}

	/** shop 사이트로 띄운다(3-A1 스펙 A1-15): DB 를 먼저 마이그레이션하고 site.type=shop 을 넣은 뒤 start 와 같다. */
	public AuthFixture startShop(boolean secureCookies, String... extra) throws Exception {
		pg.start();
		TestShop.mark(jdbcUrl(), pg.getUsername(), pg.getPassword());
		return start(secureCookies, extra);
	}

	/** 횟수 제한 시험용: 주어진 인자만(없으면 기본 한도). */
	public AuthFixture startWith(boolean secureCookies, String... args) throws Exception {
		pg.start();
		Path dir = Files.createTempDirectory("auth");
		uploads = dir.resolve("u");
		config = new ConfigFile(jdbcUrl(), pg.getUsername(), pg.getPassword(),
				URI.create("http://site.ondolith.test"), secureCookies, ConfigFile.newSealKey(), uploads,
				dir.resolve("b"), Instant.now());
		List<String> all = new ArrayList<>(List.of("--server.port=0", "--server.address=127.0.0.1"));
		all.addAll(List.of(args));
		ctx = Launcher.startRunning(config, site, all.toArray(String[]::new));
		return this;
	}

	public TestHttp http() {
		return TestHttp.of(ctx);
	}

	public Connection db() throws SQLException {
		return DriverManager.getConnection(jdbcUrl(), pg.getUsername(), pg.getPassword());
	}

	/** 계정을 만들고 역할을 준다(역할 키). 인증 시각이 있다(1-E3 — 로그인 403 밖). NULL 이 필요한 시험은 SQL 한 줄로 비운다. */
	public UUID user(String email, String... roles) throws SQLException {
		try (Connection c = db();
				PreparedStatement u = c.prepareStatement(
						"INSERT INTO users (email, password_hash, email_verified_at) VALUES (?, ?, now()) RETURNING id")) {
			u.setString(1, email);
			u.setString(2, bcrypt.encode(PASSWORD));
			UUID id;
			try (ResultSet r = u.executeQuery()) {
				r.next();
				id = r.getObject(1, UUID.class);
			}
			for (String role : roles) {
				try (PreparedStatement g = c.prepareStatement(
						"INSERT INTO user_roles (user_id, role_id) SELECT ?, id FROM roles WHERE key = ?")) {
					g.setObject(1, id);
					g.setString(2, role);
					g.executeUpdate();
				}
			}
			return id;
		}
	}

	public void sql(String sql, Object... params) throws SQLException {
		try (Connection c = db(); PreparedStatement s = c.prepareStatement(sql)) {
			for (int i = 0; i < params.length; i++) {
				s.setObject(i + 1, params[i]);
			}
			s.execute();
		}
	}

	/** 메일 설정 행을 가짜 SMTP(127.0.0.1, 평문, 인증 없음)로 바꾼다(1-E 스펙 13.1). 요청마다 읽으므로 곧바로 반영된다. */
	public void mail(int port) throws SQLException {
		sql("DELETE FROM settings WHERE key LIKE 'mail.%'");
		sql("INSERT INTO settings (key, value) VALUES ('mail.host', '127.0.0.1'), ('mail.port', ?), ('mail.tls', 'none'), "
				+ "('mail.from', 'noreply@ondolith.test')", Integer.toString(port));
	}

	/**
	 * 발송 큐의 장벽(1-E 스펙 13.1, 1-E2 계획 해석 6): 빈 편지 일감을 넣고 그 일감이 돌기를 기다린다. 스레드 하나·FIFO 라 그때 앞
	 * 일감(재시도·실패 행 포함)은 끝나 있다. 일감은 메일 설정을 먼저 보므로 설정이 있을 때만 부른다.
	 */
	public void drainMail() throws InterruptedException {
		CountDownLatch done = new CountDownLatch(1);
		ctx.getBean(MailQueue.class).enqueue(MailQueue.Kind.PASSWORD_RESET, null, site -> {
			done.countDown();
			return Optional.empty();
		});
		if (!done.await(60, TimeUnit.SECONDS)) {
			throw new AssertionError("메일 큐가 비지 않았습니다");
		}
	}

	/** 로그인하고(204 를 단언) 그 쿠키를 가진 클라이언트를 돌려준다. */
	public TestHttp loginAs(String email) throws Exception {
		TestHttp http = http();
		assertThat(http.post("/api/auth/login", loginBody(email, PASSWORD)).statusCode()).isEqualTo(204);
		return http;
	}

	/** 쿠키의 세션에 재인증 시각을 직접 넣는다(null 이면 지운다) — 창을 닫거나 다른 타입·미래 값을 시험한다. */
	public void reauthAt(TestHttp http, Object value) {
		@SuppressWarnings("unchecked")
		SessionRepository<Session> repo = ctx.getBean(SessionRepository.class);
		Session s = repo.findById(new String(Base64.getDecoder().decode(http.cookie("SESSION")), StandardCharsets.UTF_8));
		if (value == null) {
			s.removeAttribute(Reauth.AT);
		}
		else {
			s.setAttribute(Reauth.AT, value);
		}
		repo.save(s);
	}

	/** 잠금을 기다리는 연결이 n 개 이상이 될 때까지 100ms 마다 본다. 10초를 넘기면 실패(LastAdminTest.awaitWaiters 와 같은 질의). */
	public void awaitLockWaiters(int n) throws Exception {
		try (Connection o = db(); Statement s = o.createStatement()) {
			s.execute("SET statement_timeout = '5s'");
			long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
			while (true) {
				try (ResultSet r = s.executeQuery("SELECT count(DISTINCT pid) FROM pg_locks WHERE NOT granted")) {
					r.next();
					if (r.getLong(1) >= n) {
						return;
					}
				}
				if (System.nanoTime() > deadline) {
					throw new AssertionError("앱 연결 " + n + "개가 10초 안에 잠금을 기다리지 않았다");
				}
				Thread.sleep(100);
			}
		}
	}

	public long sessions() throws SQLException {
		try (Connection c = db(); ResultSet r = c.createStatement().executeQuery("SELECT count(*) FROM spring_session")) {
			r.next();
			return r.getLong(1);
		}
	}

	public static String loginBody(String email, String password) {
		return JsonMapper.builder().build().writeValueAsString(java.util.Map.of("email", email, "password", password));
	}

	@Override
	public void close() {
		if (ctx != null) {
			ctx.close();
		}
		if (database == null) {
			pg.stop();
		}
	}
}
