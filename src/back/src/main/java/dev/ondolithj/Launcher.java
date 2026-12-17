package dev.ondolithj;

import dev.ondolithj.auth.GuardCheck;
import dev.ondolithj.commerce.CommerceModule;
import dev.ondolithj.commerce.orderview.OrderViewModule;
import dev.ondolithj.config.ConfigFile;
import dev.ondolithj.config.ConfigLoad;
import dev.ondolithj.install.ContextSwitch;
import dev.ondolithj.install.InstallApplication;
import dev.ondolithj.install.InstallTarget;
import dev.ondolithj.shared.CoreVersion;
import dev.ondolithj.shared.Restart;
import dev.ondolithj.shared.SiteMode;
import dev.ondolithj.siteext.SiteExtensionModule;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.IntConsumer;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

/**
 * 설정 파일을 보고 설치 컨텍스트 또는 운영 컨텍스트를 띄운다(스펙 2.1).
 * 두 컨텍스트는 라우트 트리가 완전히 다르다 — 한 라우터에 「설치됐나」 분기를 넣지 않는다(ondolith D20).
 */
public final class Launcher {

	static final String DEFAULT_CONFIG = "./ondolith-j.properties";

	private static final Logger log = LoggerFactory.getLogger(Launcher.class);

	/** 시험이 바꿔 끼운다. */
	static IntConsumer exitHandler = System::exit;

	private static volatile ConfigurableApplicationContext current;

	private Launcher() {
	}

	public static void main(String[] args) {
		start(args, null);
	}

	/** 코어 main 과 사이트 main(SiteLauncher)이 함께 쓴다. siteModule 이 null 이면 코어만이다(사이트 확장 스펙 2.4). */
	public static void start(String[] args, Class<?> siteModule) {
		int code = run(args, siteModule);
		if (code != 0) {
			exitHandler.accept(code);
		}
	}

	static int run(String[] args) {
		return run(args, null);
	}

	/** 분기하고 기동한다. 정상 기동 0, 깨진 설정 1(FR-110). */
	static int run(String[] args, Class<?> siteModule) {
		if (List.of(args).contains("--version")) {
			System.out.println(CoreVersion.current().line());
			return 0;
		}
		if (siteModule != null) {
			checkSite(siteModule); // 첫 설치도 — 설치 컨텍스트의 코어 Flyway 가 사이트의 db/migration 을 돌리기 전에
		}
		Path config = configPath(args);
		return switch (ConfigFile.load(config)) {
			case ConfigLoad.Missing m -> {
				startInstall(config, siteModule, args);
				yield 0;
			}
			case ConfigLoad.Broken b -> {
				System.err.println("설정 파일이 잘못됐습니다: " + config.toAbsolutePath() + ": " + b.reason());
				yield 1;
			}
			case ConfigLoad.Loaded l -> {
				startRunning(l.config(), siteModule, args);
				yield 0;
			}
		};
	}

	/** 설치가 끝나면 별도 스레드가 설치 컨텍스트를 닫고 같은 인자(같은 포트)로 운영 컨텍스트를 띄운다(FR-106). */
	public static ConfigurableApplicationContext startInstall(Path configFile, String... args) {
		return startInstall(configFile, (Class<?>) null, args);
	}

	/** 설치 컨텍스트는 코어만 올린다. 사이트는 운영으로 바꿀 때 붙는다(사이트 확장 스펙 2.5). */
	public static ConfigurableApplicationContext startInstall(Path configFile, Class<?> siteModule, String... args) {
		CompletableFuture<ConfigurableApplicationContext> self = new CompletableFuture<>();
		ConfigurableApplicationContext ctx = startInstall(configFile, contextSwitch(self, siteModule, args), args);
		self.complete(ctx);
		return ctx;
	}

	/**
	 * 요청 스레드(데몬)에서 만들므로 데몬이 아님을 명시한다 — 두 컨텍스트 사이에 JVM 이 끝나지 않게.
	 * 웹 서버는 run() 이 돌아오기 전에 요청을 받으므로, 설치 컨텍스트가 넘어올 때까지 기다린다.
	 */
	static ContextSwitch contextSwitch(CompletableFuture<ConfigurableApplicationContext> self, Class<?> siteModule,
			String[] args) {
		return config -> Thread.ofPlatform().name("ondolith-switch").daemon(false)
			.start(() -> switchToRunning(self.join(), config, siteModule, args));
	}

	public static ConfigurableApplicationContext startInstall(Path configFile, ContextSwitch contextSwitch,
			String... args) {
		InstallTarget target = new InstallTarget(configFile.toAbsolutePath());
		ConfigurableApplicationContext ctx = new SpringApplicationBuilder(InstallApplication.class).initializers(c -> {
			c.getBeanFactory().registerSingleton("installTarget", target);
			c.getBeanFactory().registerSingleton("contextSwitch", contextSwitch);
		}).run(args);
		current = ctx;
		return current;
	}

	/**
	 * DB 접속 값은 기본 속성으로만 넘긴다(환경변수·파일로 새지 않게).
	 * 사이트 유형은 컨텍스트를 띄우기 전에 DB 에서 읽고, shop 일 때만 커머스 패키지를 소스로 더한다(3-A1 스펙 A1-1·A1-2).
	 * 주문이 남은 cms 는 주문 조회 패키지(orderview)만 더한다(3-F 스펙 PF-22).
	 */
	public static ConfigurableApplicationContext startRunning(ConfigFile config, String... args) {
		return startRunning(config, null, args);
	}

	/**
	 * 사이트 모듈 점검. 어느 컨텍스트든 띄우기 전이어야 한다 — 코어 Flyway 가 사이트의 db/migration 을 코어 마이그레이션으로 돌리지 않게(사이트 확장
	 * 스펙 2.3). 로더는 Spring·Flyway 가 자원을 찾는 문맥 클래스 로더다(Boot 실행 jar 에서는 Launcher 의 로더와 같다).
	 */
	static void checkSite(Class<?> siteModule) {
		if ((siteModule.getPackageName() + ".").startsWith("dev.ondolithj.")) {
			throw new IllegalArgumentException("사이트 모듈은 dev.ondolithj 밖의 패키지여야 합니다: " + siteModule.getName());
		}
		ClassLoader loader = Thread.currentThread().getContextClassLoader();
		List<String> problems = GuardCheck.classpathProblems(loader != null ? loader : Launcher.class.getClassLoader(),
				Launcher.class.getProtectionDomain().getCodeSource().getLocation());
		if (!problems.isEmpty()) {
			throw new IllegalStateException("사이트 jar 의 classpath 점검 실패:\n- " + String.join("\n- ", problems));
		}
	}

	/**
	 * siteModule 이 있으면 코어 내부 SiteExtensionModule 과 그 모듈을 소스로 더한다(사이트 확장 스펙 2.4). 유형 재조립도 같은 모듈을 넘긴다.
	 * 사이트 모듈은 dev.ondolithj 밖이어야 한다 — 기동 점검이 그 패키지를 사이트 몫으로 본다.
	 */
	public static ConfigurableApplicationContext startRunning(ConfigFile config, Class<?> siteModule, String... args) {
		if (siteModule != null) {
			checkSite(siteModule);
		}
		SiteMode mode;
		try (Connection c = DriverManager.getConnection(config.dbUrl(), config.dbUser(), config.dbPassword())) {
			mode = SiteMode.read(c);
		} catch (SQLException e) {
			// 원인을 잇지 않는다 — 접속 오류 문구에 JDBC 주소·계정이 실릴 수 있다(원문 86 6.6)
			throw new IllegalStateException("사이트 유형을 읽지 못했습니다(SQLState " + e.getSQLState() + ")");
		}
		Class<?>[] sources = switch (mode) {
			case SHOP -> new Class<?>[] { RunningApplication.class, CommerceModule.class };
			case CMS_ORDERS -> new Class<?>[] { RunningApplication.class, OrderViewModule.class };
			case CMS -> new Class<?>[] { RunningApplication.class };
		};
		if (siteModule != null) {
			sources = Stream.concat(Arrays.stream(sources), Stream.of(SiteExtensionModule.class, siteModule))
				.toArray(Class<?>[]::new);
		}
		current = new SpringApplicationBuilder(sources).initializers(c -> {
			c.getBeanFactory().registerSingleton("siteMode", mode);
			if (siteModule != null) {
				c.getBeanFactory().registerSingleton("sitePackage", new GuardCheck.SitePackage(siteModule.getPackageName()));
			}
			c.getBeanFactory().registerSingleton("restart", new Restart(() -> restartRunning(c, config, siteModule, args)));
		}).properties(Map.of("spring.datasource.url", config.dbUrl(), "spring.datasource.username", config.dbUser(),
					"spring.datasource.password", config.dbPassword(),
					// 사진 저장 폴더(1-C3 스펙 5.1). 설치처마다 설정 파일의 upload.dir 로 바꾼다
					"ondolithj.upload-dir", config.uploadDir().toString(),
					// 메일 링크 기준 주소와 SMTP 비밀번호 봉인 키(1-E1 스펙 3.2). 시험은 같은 이름을 -- 인자로 덮는다
					"ondolithj.site-url", config.siteUrl().toString(), "ondolithj.seal-key", config.sealKey(),
					// 원본 확인 값(4-A 스펙 PA-2). "" 이면 꺼진다 — Map.of 는 10쌍이 끝이라 값이 없어도 늘 넘긴다
					"ondolithj.origin-secret", config.originSecret(),
					// 세션 쿠키(스펙 3절). 세션은 Phase 1 에서 생긴다
					"server.servlet.session.cookie.http-only", "true", "server.servlet.session.cookie.same-site", "lax",
					"server.servlet.session.cookie.secure", Boolean.toString(config.secureCookies())))
			// 백업 폴더와 설정 파일 자리(6-D — 업로드 폴더가 설정 파일을 품으면 백업을 거절한다). properties 는 앞 값에 더한다(putAll) — 위 Map.of 가 10쌍으로 차서 따로 넘긴다
			.properties(Map.of("ondolithj.backup-dir", config.backupDir().toString(), "ondolithj.config-file",
					configPath(args).toAbsolutePath().normalize().toString()))
			.run(args);
		return current;
	}

	/** 시험용: 마지막으로 띄운 컨텍스트. */
	public static ConfigurableApplicationContext current() {
		return current;
	}

	/** 설치 컨텍스트를 닫고(정상 종료라 202 응답을 마친다) 운영 컨텍스트를 띄운다. 실패하면 종료 1 — 설정 파일이 있으니 다시 시작하면 운영으로 뜬다. */
	static void switchToRunning(ConfigurableApplicationContext installCtx, ConfigFile config, Class<?> siteModule,
			String[] args) {
		try {
			installCtx.close();
			startRunning(config, siteModule, args);
		} catch (Throwable t) {
			log.error("운영 모드로 바꾸지 못했습니다. 다시 시작하면 운영 모드로 뜹니다", t);
			exitHandler.accept(1);
		}
	}

	/** 사이트 유형을 바꾼 뒤(3-A1 스펙 2.4) 운영 컨텍스트를 닫고(정상 종료) 같은 인자로 다시 띄운다. 새 컨텍스트가 유형을 다시 읽는다. 실패하면 종료 1(R-3). */
	static void restartRunning(ConfigurableApplicationContext old, ConfigFile config, Class<?> siteModule, String[] args) {
		try {
			old.close();
			startRunning(config, siteModule, args);
		} catch (Throwable t) {
			log.error("사이트 유형을 바꿔 다시 띄우지 못했습니다. settings 의 site.type 을 되돌린 뒤 다시 시작하세요", t);
			exitHandler.accept(1);
		}
	}

	static Path configPath(String[] args) {
		for (String a : args) {
			if (a.startsWith("--config=")) {
				return Path.of(a.substring("--config=".length()));
			}
		}
		return Path.of(DEFAULT_CONFIG);
	}
}
