package dev.ondolithj;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import dev.ondolithj.auth.AuthFixture;
import dev.ondolithj.config.ConfigFile;
import dev.ondolithj.shared.Restart;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.PrintStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.Instant;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import javax.sql.DataSource;
import java.util.Properties;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

class LauncherTest {

	@TempDir
	Path dir;

	@AfterEach
	void restoreExit() {
		Launcher.exitHandler = System::exit;
	}

	/** NFR-305: {@code --version} 은 설정 파일을 읽지 않고 판만 찍는다. 깨진 설정을 함께 줘서, 읽으면 1 이 되게 한다. */
	@Test
	void version_인자는_설정을_읽지_않고_판_한_줄() throws IOException {
		Path config = dir.resolve("ondolith-j.properties");
		Files.writeString(config, "db.user=app\n");
		Properties build = new Properties();
		try (InputStream in = getClass().getResourceAsStream("/META-INF/build-info.properties")) {
			build.load(in);
		}
		PrintStream original = System.out;
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		System.setOut(new PrintStream(out, true, StandardCharsets.UTF_8));
		int code;
		try {
			code = Launcher.run(new String[] { "--version", "--config=" + config });
		} finally {
			System.setOut(original);
		}
		assertThat(code).isZero();
		assertThat(out.toString(StandardCharsets.UTF_8))
			.isEqualTo("ondolith-j " + build.getProperty("build.version") + System.lineSeparator());
	}

	@Test
	void 깨진_설정_파일이면_종료_코드_1_과_한_줄_오류() throws IOException {
		Path config = dir.resolve("ondolith-j.properties");
		Files.writeString(config, "db.user=app\n");
		PrintStream original = System.err;
		ByteArrayOutputStream err = new ByteArrayOutputStream();
		System.setErr(new PrintStream(err, true, StandardCharsets.UTF_8));
		int code;
		try {
			code = Launcher.run(new String[] { "--config=" + config });
		} finally {
			System.setErr(original);
		}
		assertThat(code).isEqualTo(1);
		assertThat(err.toString(StandardCharsets.UTF_8)).contains("설정 파일이 잘못됐습니다").contains(config.toString())
				.contains("db.url");
	}

	/**
	 * 기동 점검의 미사용 권한 WARN 은 PR 마다 정해진 집합이다(Phase 2 스펙 1.5·BQ17 — 2-E2 뒤 0). 1-E 까지는 「WARN 이 없다」였다(E2-12).
	 * 3-A1(스펙 A1-5, P3A1-9): cms 는 쇼핑몰 전용 키를 WARN 대신 INFO 한 줄로 접고, shop 은 모든 키를 센다.
	 */
	static Set<String> unusedWarnings(CapturedOutput out) {
		return Pattern.compile("어느 API 도 쓰지 않는 권한: ([a-z._]+)").matcher(out.getAll()).results().map(m -> m.group(1))
			.collect(Collectors.toSet());
	}

	static final String SHOP_INFO = "사이트 유형 cms — 쇼핑몰이 아니라 등록하지 않은 API·권한: ";

	@Test
	@ExtendWith(OutputCaptureExtension.class)
	void P3A1_9_cms_기동은_미사용_권한_WARN_이_없고_INFO_한_줄에_product_manage(CapturedOutput out) throws Exception {
		try (AuthFixture f = new AuthFixture().start(false)) {
			assertThat(f.ctx.isRunning()).isTrue();
		}
		assertThat(out.getAll()).contains("Started");
		assertThat(unusedWarnings(out)).isEmpty();
		assertThat(out.getAll().lines().filter(l -> l.contains(SHOP_INFO))).singleElement().asString()
			.endsWith(SHOP_INFO + "product.manage, product.view, payment.view, order.update, order.view, order.cancel, order.refund, order.return").contains("INFO");
	}

	@Test
	@ExtendWith(OutputCaptureExtension.class)
	void P3A1_9_shop_기동은_WARN_도_INFO_줄도_없다(CapturedOutput out) throws Exception {
		try (AuthFixture f = new AuthFixture().startShop(false)) {
			assertThat(f.ctx.isRunning()).isTrue();
		}
		assertThat(out.getAll()).contains("Started");
		assertThat(unusedWarnings(out)).isEmpty();
		assertThat(out.getAll()).doesNotContain(SHOP_INFO);
	}

	@Test
	void 설치_컨텍스트에는_DataSource_가_없다() {
		try (var ctx = Launcher.startInstall(dir.resolve("ondolith-j.properties"), "--server.port=0")) {
			assertThat(ctx.getBeanNamesForType(DataSource.class)).isEmpty();
		}
	}

	@Test
	void 설치_컨텍스트에는_세션_저장소가_없다() {
		try (var ctx = Launcher.startInstall(dir.resolve("ondolith-j.properties"), "--server.port=0")) {
			assertThat(ctx.getBeanNamesForType(org.springframework.session.SessionRepository.class)).isEmpty();
		}
	}

	@Test
	void 설치_컨텍스트에는_작업_로그_기록기가_없다() {
		try (var ctx = Launcher.startInstall(dir.resolve("ondolith-j.properties"), "--server.port=0")) {
			assertThat(ctx.getBeanNamesForType(dev.ondolithj.shared.OperationLog.class)).isEmpty();
		}
	}

	@Test
	void 설치_컨텍스트에는_원본_확인_필터가_없다() {
		try (var ctx = Launcher.startInstall(dir.resolve("ondolith-j.properties"), "--server.port=0")) {
			assertThat(ctx.getBeanNamesForType(dev.ondolithj.shared.OriginCheck.class)).isEmpty();
		}
	}

	/** 관리자를 만들어 headers 로 로그인하고(204) 그 로그인 작업 로그의 host(ip). */
	static String adminLoginIp(AuthFixture f, String email, Map<String, String> headers) throws Exception {
		UUID id = f.user(email, "admin");
		assertThat(f.http().post("/api/auth/login", AuthFixture.loginBody(email, AuthFixture.PASSWORD), headers).statusCode())
			.isEqualTo(204);
		try (Connection c = f.db();
				PreparedStatement s = c
					.prepareStatement("SELECT host(ip) FROM operation_logs WHERE action = 'auth.login' AND actor_user_id = ?")) {
			s.setObject(1, id);
			try (ResultSet r = s.executeQuery()) {
				assertThat(r.next()).isTrue();
				return r.getString(1);
			}
		}
	}

	/**
	 * 4-A 스펙 2절 「켜는 차례」(P4A-8)와 재시작(P4A-13). 같은 pg 에서 설정 없는 ConfigFile 로 띄웠다가, 같은 값을 넣은 ConfigFile 로 다시
	 * 띄우고, 사이트 유형 전환이 타는 재시작(Restart 빈 → restartRunning)을 한 번 거친다. 값은 설정 파일에서 Launcher 를 거쳐 온다(기동 인자 아님).
	 */
	@Test
	@Timeout(180)
	void P4A_8_P4A_13_같은_값을_넣고_다시_띄우면_XFF_를_보고_재시작에도_남는다() throws Exception {
		AtomicInteger code = new AtomicInteger(-1);
		Launcher.exitHandler = code::set;
		String secret = "not-a-real-origin-secret-1111111111";
		Map<String, String> via = Map.of("X-Origin-Verify", secret, "X-Forwarded-For", "203.0.113.66, 198.51.100.7");
		AuthFixture f = new AuthFixture();
		try {
			f.pg.start();
			ConfigFile off = new ConfigFile(f.pg.getJdbcUrl(), f.pg.getUsername(), f.pg.getPassword(),
					URI.create("http://site.ondolith.test"), false, ConfigFile.newSealKey(), dir.resolve("u"), dir.resolve("b"),
					Instant.now());
			f.ctx = Launcher.startRunning(off, "--server.port=0", "--server.address=127.0.0.1");
			// 1. 설정 없음: CloudFront 헤더를 먼저 붙여도 지금 그대로다(잠기지 않는다) — 키는 TCP 피어
			assertThat(adminLoginIp(f, "p4a8-a@ondolith.test", via)).isEqualTo("127.0.0.1");
			// 2. 같은 값을 설정 파일에 넣고 다시 띄운다
			f.ctx.close();
			ConfigFile on = new ConfigFile(off.dbUrl(), off.dbUser(), off.dbPassword(), off.siteUrl(), off.secureCookies(),
					off.sealKey(), off.uploadDir(), off.backupDir(), off.installedAt(), secret);
			f.ctx = Launcher.startRunning(on, "--server.port=0", "--server.address=127.0.0.1");
			assertThat(adminLoginIp(f, "p4a8-b@ondolith.test", via)).isEqualTo("198.51.100.7");
			assertThat(f.http().get("/api/me").statusCode()).isEqualTo(403);
			// 3. 사이트 유형 전환과 같은 재시작 — 설정 파일을 다시 읽지 않고 같은 ConfigFile 로 띄운다
			var before = f.ctx;
			assertThat(before.getBean(Restart.class).request()).isTrue();
			for (int i = 0; i < 300 && Launcher.current() == before; i++) {
				Thread.sleep(100);
			}
			assertThat(Launcher.current()).isNotSameAs(before);
			f.ctx = Launcher.current();
			assertThat(f.http().get("/api/me").statusCode()).isEqualTo(403);
			assertThat(adminLoginIp(f, "p4a13@ondolith.test", via)).isEqualTo("198.51.100.7");
			assertThat(code.get()).isEqualTo(-1);
		}
		finally {
			f.close();
		}
	}

	@Test
	void 설치_컨텍스트가_준비되기_전에_온_전환_요청도_설치_컨텍스트를_닫는다() throws Exception {
		AtomicInteger code = new AtomicInteger(-1);
		Launcher.exitHandler = code::set;
		// 운영 컨텍스트는 못 뜨는 설정 — 이 시험은 설치 컨텍스트가 닫히는지만 본다
		ConfigFile unreachable = new ConfigFile("jdbc:postgresql://127.0.0.1:1/none", "app", "x",
				URI.create("http://site.ondolith.test"), false, ConfigFile.newSealKey(), dir.resolve("u"), dir.resolve("b"),
				Instant.now());
		CompletableFuture<org.springframework.context.ConfigurableApplicationContext> self = new CompletableFuture<>();
		Launcher.contextSwitch(self, null, new String[] { "--server.port=0",
				"--spring.datasource.hikari.initialization-fail-timeout=1" }).requestRunning(unreachable);
		var installCtx = Launcher.startInstall(dir.resolve("ondolith-j.properties"), cfg -> {
		}, "--server.port=0");
		self.complete(installCtx);
		// 전환 스레드가 끝날 때까지(운영 기동 실패 → 종료 1) 기다린다. 먼저 끝내면 exitHandler 가 System::exit 로 돌아간 뒤 불린다
		for (int i = 0; i < 300 && code.get() == -1; i++) {
			Thread.sleep(100);
		}
		assertThat(installCtx.isActive()).isFalse();
		assertThat(code.get()).isEqualTo(1);
	}

	@Test
	void spring_mail_host_를_주어도_발송기_빈이_생기지_않는다() throws Exception {
		try (AuthFixture f = new AuthFixture().start(false, "--spring.mail.host=127.0.0.1")) {
			assertThat(f.ctx.containsBean("mailSender")).isFalse();
			// 스타터의 빈 타입은 JavaMailSenderImpl 이라 「끝나는」 이름으로 보면 헛돈다 — 단순 이름에 든 것을 본다
			for (String name : f.ctx.getBeanDefinitionNames()) {
				Class<?> type = f.ctx.getType(name);
				assertThat(type == null ? "" : type.getSimpleName()).as("빈 %s", name).doesNotContain("MailSender");
			}
		}
	}

	@Test
	void site_url_과_seal_key_를_운영_컨텍스트에_넘긴다() throws Exception {
		try (AuthFixture f = new AuthFixture().start(false)) {
			assertThat(f.ctx.getEnvironment().getProperty("ondolithj.site-url")).isEqualTo("http://site.ondolith.test");
			assertThat(f.ctx.getEnvironment().getProperty("ondolithj.seal-key")).isEqualTo(f.config.sealKey());
		}
	}

	@Test
	@ExtendWith(OutputCaptureExtension.class)
	void P3A1_5_모드_읽기의_연결이_실패하면_운영_컨텍스트를_띄우지_않고_출력에_DB_비밀번호와_JDBC_주소가_없다(CapturedOutput out)
			throws Exception {
		String url = "jdbc:postgresql://127.0.0.1:" + SwitchTest.freePort() + "/p3a1";
		ConfigFile config = new ConfigFile(url, "app", "p3a1-secret-pw", URI.create("http://site.ondolith.test"), false,
				ConfigFile.newSealKey(), dir.resolve("u"), dir.resolve("b"), Instant.now());
		var before = Launcher.current();
		Throwable thrown = catchThrowable(() -> Launcher.startRunning(config, "--server.port=0", "--server.address=127.0.0.1",
				"--spring.datasource.hikari.initialization-fail-timeout=1"));
		assertThat(thrown).hasMessageContaining("사이트 유형을 읽지 못했습니다");
		assertThat(Launcher.current()).isSameAs(before);
		StringWriter stack = new StringWriter();
		thrown.printStackTrace(new PrintWriter(stack));
		assertThat(out.getAll() + stack).doesNotContain("p3a1-secret-pw").doesNotContain(url);
	}

	/**
	 * 사이트 확장 스펙 2.3: 설정 파일이 없는 첫 설치에서도 classpath 점검이 설치 컨텍스트보다 먼저다 — 설치 컨텍스트의 코어 Flyway 가 사이트 jar 의
	 * db/migration 을 돌리지 않게. 점검은 Spring·Flyway 가 자원을 찾는 문맥 클래스 로더를 본다.
	 */
	@Test
	void 사이트_jar_에_db_migration_이_있으면_첫_설치도_설치_컨텍스트를_띄우기_전에_멈춘다() throws Exception {
		Path site = dir.resolve("site");
		Files.createDirectories(site.resolve("db/migration"));
		Files.writeString(site.resolve("db/migration/V99__site.sql"), "SELECT 1;");
		Path config = dir.resolve("ondolith-j.properties");
		Thread thread = Thread.currentThread();
		ClassLoader original = thread.getContextClassLoader();
		var before = Launcher.current();
		Throwable thrown;
		try (var loader = new java.net.URLClassLoader(new java.net.URL[] { site.toUri().toURL() }, original)) {
			thread.setContextClassLoader(loader);
			thrown = catchThrowable(() -> Launcher.run(new String[] { "--config=" + config, "--server.port=0",
					"--server.address=127.0.0.1" }, example.site.ExampleSite.class));
		} finally {
			thread.setContextClassLoader(original);
			if (Launcher.current() != before) {
				Launcher.current().close();
			}
		}
		assertThat(thrown).hasMessageContaining("classpath 점검 실패").hasMessageContaining("db/migration");
		assertThat(Launcher.current()).isSameAs(before);
		assertThat(config).doesNotExist();
	}
}
