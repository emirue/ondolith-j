package dev.ondolithj.mail;

import static org.assertj.core.api.Assertions.assertThat;

import dev.ondolithj.Launcher;
import dev.ondolithj.auth.AuthFixture;
import dev.ondolithj.config.ConfigFile;
import dev.ondolithj.mail.MailSettings.State;
import dev.ondolithj.shared.Seal;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ConfigurableApplicationContext;

@ExtendWith(OutputCaptureExtension.class)
class MailSettingsTest {

	private static final String PASS = "smtp-pass-9f3a";
	private static final String WARN = "저장된 SMTP 비밀번호를 열 수 없습니다. 메일 설정 화면에서 다시 입력하세요";

	private final Seal seal = new Seal(ConfigFile.newSealKey());
	private final Seal other = new Seal(ConfigFile.newSealKey());

	private static Map<String, String> base() {
		Map<String, String> m = new HashMap<>();
		m.put("mail.host", "smtp.ondolith.test");
		m.put("mail.port", "587");
		m.put("mail.from", "noreply@ondolith.test");
		return m;
	}

	private static Map<String, String> with(Map<String, String> m, String key, String value) {
		m.put(key, value);
		return m;
	}

	@Test
	void 상태는_비밀번호가_열리지_않으면_unreadable_칸이_비면_missing_나머지는_configured() {
		assertThat(MailSettings.state(Map.of(), seal)).isEqualTo(State.MISSING);
		assertThat(MailSettings.state(base(), seal)).isEqualTo(State.CONFIGURED);
		assertThat(MailSettings.state(with(base(), "mail.password", seal.seal("mail.password", PASS)), seal))
			.isEqualTo(State.CONFIGURED);
		assertThat(MailSettings.state(with(base(), "mail.password", other.seal("mail.password", PASS)), seal))
			.isEqualTo(State.UNREADABLE);
		// 1번(열 수 없음)이 2번(빈 칸)보다 먼저다
		Map<String, String> noHost = Map.of("mail.password", other.seal("mail.password", PASS));
		assertThat(MailSettings.state(noHost, seal)).isEqualTo(State.UNREADABLE);
		assertThat(MailSettings.state(Map.of("mail.host", "h", "mail.port", "587"), seal)).isEqualTo(State.MISSING);
		assertThat(MailSettings.state(with(base(), "mail.port", ""), seal)).isEqualTo(State.MISSING);
		// AAD 는 키 이름이다
		assertThat(MailSettings.state(with(base(), "mail.password", seal.seal("other.key", PASS)), seal))
			.isEqualTo(State.UNREADABLE);
		assertThat(State.CONFIGURED.key()).isEqualTo("configured");
		assertThat(State.UNREADABLE.key()).isEqualTo("unreadable");
	}

	@Test
	void 설정은_configured_일_때만이고_비밀번호는_연_값_tls_는_모르는_값이면_starttls() {
		Map<String, String> m = with(base(), "mail.password", seal.seal("mail.password", PASS));
		m.put("mail.username", "smtp-user");
		m.put("mail.from_name", "온돌");
		SmtpTransport.Config c = MailSettings.config(m, seal).orElseThrow();
		assertThat(c.host()).isEqualTo("smtp.ondolith.test");
		assertThat(c.port()).isEqualTo(587);
		assertThat(c.password()).isEqualTo(PASS);
		assertThat(c.username()).isEqualTo("smtp-user");
		assertThat(c.from()).isEqualTo("noreply@ondolith.test");
		assertThat(c.fromName()).isEqualTo("온돌");
		assertThat(c.tls()).isEqualTo("starttls");

		for (String[] row : new String[][] { { "abc", "starttls" }, { "none", "none" }, { "tls", "tls" },
				{ "", "starttls" }, { "NONE", "starttls" } }) {
			assertThat(MailSettings.config(with(base(), "mail.tls", row[0]), seal).orElseThrow().tls())
				.as("mail.tls=%s", row[0])
				.isEqualTo(row[1]);
		}

		Map<String, String> userOnly = with(base(), "mail.username", "smtp-user");
		SmtpTransport.Config u = MailSettings.config(userOnly, seal).orElseThrow();
		assertThat(u.username()).isEqualTo("smtp-user");
		assertThat(u.password()).isNull();
		SmtpTransport.Config bare = MailSettings.config(base(), seal).orElseThrow();
		assertThat(bare.username()).isEmpty();
		assertThat(bare.fromName()).isEmpty();
		assertThat(bare.password()).isNull();

		assertThat(MailSettings.config(Map.of(), seal)).isEmpty();
		assertThat(MailSettings.config(with(base(), "mail.password", other.seal("mail.password", PASS)), seal))
			.isEmpty();
		assertThat(MailSettings.config(with(base(), "mail.port", "abc"), seal)).isEmpty();
	}

	/** 주 세션 Ruling: 화면이 「설정됨」이면 시험 발송이 409 가 되는 어긋남이 없다. */
	@Test
	void 정수가_아닌_포트면_state_와_config_가_같은_결론() {
		for (String port : new String[] { "abc", "0", "70000", "", "-1", " 587", "587 ", "5.87", "99999999999" }) {
			Map<String, String> m = with(base(), "mail.port", port);
			assertThat(MailSettings.state(m, seal)).as("port=%s", port).isEqualTo(State.MISSING);
			assertThat(MailSettings.config(m, seal)).as("port=%s", port).isEmpty();
		}
		for (String port : new String[] { "1", "587", "65535" }) {
			Map<String, String> m = with(base(), "mail.port", port);
			assertThat(MailSettings.state(m, seal)).as("port=%s", port).isEqualTo(State.CONFIGURED);
			assertThat(MailSettings.config(m, seal).orElseThrow().port()).isEqualTo(Integer.parseInt(port));
		}
		// 비밀번호를 열 수 없으면 포트가 나빠도 unreadable(1번이 먼저) — config 는 비어 있다
		Map<String, String> both = with(with(base(), "mail.port", "abc"), "mail.password",
				other.seal("mail.password", PASS));
		assertThat(MailSettings.state(both, seal)).isEqualTo(State.UNREADABLE);
		assertThat(MailSettings.config(both, seal)).isEmpty();
	}

	@Test
	void 읽기는_일곱_키와_사이트_이름을_질의_하나로_가져온다() throws Exception {
		assertThat(MailSettings.KEYS).containsExactly("mail.host", "mail.port", "mail.tls", "mail.username",
				"mail.password", "mail.from", "mail.from_name");
		try (AuthFixture f = new AuthFixture().start(false)) {
			f.sql("INSERT INTO settings (key, value) VALUES ('mail.host', 'smtp.ondolith.test'), "
					+ "('mail.port', '587'), ('mail.from', 'noreply@ondolith.test'), ('site.type', 'x')");
			f.sql("INSERT INTO settings (key, value) VALUES ('site.name', '온돌')"
					+ " ON CONFLICT (key) DO UPDATE SET value = EXCLUDED.value");
			Map<String, String> values = f.ctx.getBean(MailSettings.class).read();
			assertThat(values).containsEntry("mail.host", "smtp.ondolith.test")
				.containsEntry("mail.port", "587")
				.containsEntry("mail.from", "noreply@ondolith.test")
				.containsEntry("site.name", "온돌")
				.doesNotContainKey("site.type")
				.doesNotContainKey("mail.tls");
			// 캐시가 없다: 저장하는 즉시 바뀐다
			f.sql("UPDATE settings SET value = '2525' WHERE key = 'mail.port'");
			assertThat(f.ctx.getBean(MailSettings.class).read()).containsEntry("mail.port", "2525");
		}
	}

	@Test
	void 기동_때_열리지_않는_비밀번호_행이면_WARN_한_줄이고_값이_없다(CapturedOutput out) throws Exception {
		Path dir = Files.createTempDirectory("mailsettings");
		try (AuthFixture f = new AuthFixture().start(false)) {
			assertThat(out.getAll()).doesNotContain(WARN);
			String sealed = new Seal(ConfigFile.newSealKey()).seal("mail.password", PASS);
			f.sql("INSERT INTO settings (key, value) VALUES ('mail.password', ?)", sealed);

			ConfigurableApplicationContext second = Launcher.startRunning(
					new ConfigFile(f.pg.getJdbcUrl(), f.pg.getUsername(), f.pg.getPassword(),
							URI.create("http://site.ondolith.test"), false, ConfigFile.newSealKey(), dir.resolve("u"),
							dir.resolve("b"), Instant.now()),
					"--server.port=0", "--server.address=127.0.0.1");
			second.close();

			List<String> lines = out.getAll().lines().filter(l -> l.contains(WARN)).toList();
			assertThat(lines).hasSize(1);
			assertThat(lines.get(0)).endsWith(WARN).contains("WARN");
			assertThat(out.getAll()).doesNotContain(PASS).doesNotContain(sealed);
		}
		finally {
			try (var walk = Files.walk(dir)) {
				walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
			}
		}
	}

	@Test
	void 열리는_비밀번호나_행_없음은_WARN_이_없다(CapturedOutput out) throws Exception {
		try (AuthFixture f = new AuthFixture().start(false)) {
			MailSettings ms = f.ctx.getBean(MailSettings.class);
			ms.warnUnreadable();
			assertThat(out.getAll()).doesNotContain(WARN);
			f.sql("INSERT INTO settings (key, value) VALUES ('mail.password', ?)",
					f.ctx.getBean(Seal.class).seal("mail.password", PASS));
			ms.warnUnreadable();
			assertThat(out.getAll()).doesNotContain(WARN);
		}
	}
}
