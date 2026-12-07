package dev.ondolithj.mail;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import dev.ondolithj.Launcher;
import dev.ondolithj.auth.AuthFixture;
import dev.ondolithj.mail.MailQueue.Kind;
import dev.ondolithj.mail.MailQueue.Letter;
import dev.ondolithj.shared.Seal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ConfigurableApplicationContext;

/**
 * 발송 큐(1-E 스펙 6.3·13.1 장벽). 고정물은 기본 큐 상한(100)이고, 넘침·종료만 같은 DB 로 띄운 둘째 운영 컨텍스트에서 본다
 * (1-E2 계획 해석 25). 받는 주소는 시험마다 고유하다.
 */
@ExtendWith(OutputCaptureExtension.class)
class MailQueueTest {

	static final String PASS = "smtp-pass-9f3a";

	static final String REJECT = "550 5.1.1 <someone@example.test>: Recipient address rejected";

	static final Duration WAIT = Duration.ofSeconds(10);

	static final AtomicInteger SEQ = new AtomicInteger();

	static AuthFixture f;

	static FakeSmtp smtp;

	static MailQueue queue;

	@BeforeAll
	static void start() throws Exception {
		f = new AuthFixture().start(false, "--ondolithj.mail.retry-delays=50ms,50ms",
				"--ondolithj.mail.connect-timeout=2s", "--ondolithj.mail.io-timeout=10s",
				"--ondolithj.mail.exchange-timeout=10s");
		smtp = FakeSmtp.start(new FakeSmtp.Script());
		queue = f.ctx.getBean(MailQueue.class);
	}

	@AfterAll
	static void stop() throws InterruptedException {
		try {
			smtp.close();
		}
		finally {
			f.close();
		}
	}

	@BeforeEach
	void receiving() throws SQLException {
		f.mail(smtp.port());
	}

	static String email() {
		return "queue" + SEQ.incrementAndGet() + "@ondolith.test";
	}

	static Letter letter(UUID id, String to) {
		return new Letter(id, to, "[큐] 시험", "본문\n\nhttp://site.ondolith.test/password/new#" + "Q".repeat(43) + "\n");
	}

	static long rows(UUID target) throws SQLException {
		return count("SELECT count(*) FROM operation_logs WHERE action = 'mail.failed' AND target_id = ?",
				target.toString());
	}

	static long count(String sql, String param) throws SQLException {
		try (Connection c = f.db(); PreparedStatement s = c.prepareStatement(sql)) {
			s.setString(1, param);
			try (ResultSet r = s.executeQuery()) {
				r.next();
				return r.getLong(1);
			}
		}
	}

	/** 둘째 운영 컨텍스트(같은 DB·같은 설정 파일). */
	static ConfigurableApplicationContext second(String... extra) {
		List<String> args = new ArrayList<>(List.of("--server.port=0", "--server.address=127.0.0.1"));
		args.addAll(List.of(extra));
		return Launcher.startRunning(f.config, args.toArray(String[]::new));
	}

	static void awaitConnections(FakeSmtp s, int n) throws InterruptedException {
		long end = System.nanoTime() + WAIT.toNanos();
		while (s.connections() < n) {
			if (System.nanoTime() > end) {
				throw new AssertionError("가짜 SMTP 연결이 " + n + "개가 되지 않았습니다");
			}
			Thread.sleep(20);
		}
	}

	static long senders() {
		return Thread.getAllStackTraces().keySet().stream().filter(t -> t.getName().equals("mail-sender")).count();
	}

	@Test
	void 일감은_받는_주소로_한_통_가고_실패가_없으면_행이_없다() throws Exception {
		UUID id = UUID.randomUUID();
		String to = email();
		queue.enqueue(Kind.ACCOUNT_CREATED, id, site -> Optional.of(letter(id, to)));
		f.drainMail();
		FakeSmtp.Received got = smtp.await(to, Duration.ofSeconds(1));
		assertThat(got.rcpts()).containsExactly(to);
		assertThat(got.message().getSubject()).isEqualTo("[큐] 시험");
		assertThat(rows(id)).isZero();
	}

	@Test
	void 세_번_시도_뒤_mail_failed_system_행_하나_주소와_서버_문장_없음(CapturedOutput out) throws Exception {
		try (FakeSmtp rejecting = FakeSmtp.start(new FakeSmtp.Script().auth("smtp-user", PASS).reply("RCPT", REJECT))) {
			f.mail(rejecting.port());
			f.sql("INSERT INTO settings (key, value) VALUES ('mail.username', 'smtp-user'), ('mail.password', ?)",
					f.ctx.getBean(Seal.class).seal("mail.password", PASS));
			UUID id = UUID.randomUUID();
			String to = email();
			Letter l = letter(id, to);
			queue.enqueue(Kind.ACCOUNT_CREATED, id, site -> Optional.of(l));
			f.drainMail();

			assertThat(rejecting.connections()).isEqualTo(3);
			assertThat(rejecting.commands()).contains("AUTH");
			try (Connection c = f.db();
					PreparedStatement s = c.prepareStatement("SELECT actor_user_id, actor_email, ip, target_type, summary "
							+ "FROM operation_logs WHERE action = 'mail.failed' AND target_id = ?")) {
				s.setString(1, id.toString());
				try (ResultSet r = s.executeQuery()) {
					assertThat(r.next()).isTrue();
					assertThat(r.getObject(1)).isNull();
					assertThat(r.getString(2)).isEmpty();
					assertThat(r.getObject(3)).isNull();
					assertThat(r.getString(4)).isEqualTo("user");
					assertThat(r.getString(5)).isEqualTo("account_created rejected 550");
					assertThat(r.next()).isFalse();
				}
			}
			List<String> errors = out.getAll().lines().filter(x -> x.contains("메일 발송 실패")).toList();
			assertThat(errors).hasSize(1);
			assertThat(errors.get(0)).contains("ERROR").endsWith("메일 발송 실패: 종류 account_created 시도 3 분류 rejected 코드 550");
			assertThat(out.getAll()).doesNotContain(to)
				.doesNotContain("someone@example.test")
				.doesNotContain("Recipient address rejected")
				.doesNotContain("Q".repeat(43))
				.doesNotContain(PASS);
		}
	}

	@Test
	void 큐가_넘치면_생성과_강제_재설정은_mail_failed_dropped_행_하나_재설정_요청은_행이_없다(CapturedOutput out)
			throws Exception {
		ConfigurableApplicationContext ctx = null;
		try (FakeSmtp held = FakeSmtp.start(new FakeSmtp.Script().holdGreeting())) {
			try {
				ctx = second("--ondolithj.mail.queue-capacity=1", "--ondolithj.mail.io-timeout=10s",
						"--ondolithj.mail.exchange-timeout=10s");
				MailQueue small = ctx.getBean(MailQueue.class);
				f.mail(held.port());
				String a = email();
				String b = email();
				small.enqueue(Kind.ACCOUNT_CREATED, UUID.randomUUID(), site -> Optional.of(letter(UUID.randomUUID(), a)));
				awaitConnections(held, 1);
				small.enqueue(Kind.ACCOUNT_CREATED, UUID.randomUUID(), site -> Optional.of(letter(UUID.randomUUID(), b)));

				UUID x = UUID.randomUUID();
				UUID y = UUID.randomUUID();
				// 익명 종류에도 대상을 준다 — 행을 막는 것이 대상 유무가 아니라 종류임을 본다(1-E3 의 가입 링크는 계정 id 를 담는다)
				UUID z = UUID.randomUUID();
				String c = email();
				small.enqueue(Kind.ACCOUNT_CREATED, x, site -> Optional.of(letter(x, c)));
				small.enqueue(Kind.PASSWORD_RESET_FORCED, y, site -> Optional.of(letter(y, c)));
				small.enqueue(Kind.PASSWORD_RESET, z, site -> Optional.of(letter(z, c)));

				assertThat(count("SELECT count(*) FROM operation_logs WHERE target_id = ? AND summary = 'account_created dropped'",
						x.toString())).isEqualTo(1);
				assertThat(rows(x)).isEqualTo(1);
				assertThat(count("SELECT count(*) FROM operation_logs WHERE target_id = ? AND summary = 'password_reset_forced dropped'",
						y.toString())).isEqualTo(1);
				assertThat(rows(y)).isEqualTo(1);
				assertThat(count("SELECT count(*) FROM operation_logs WHERE target_id = ?", z.toString())).isZero();
				List<String> warns = out.getAll().lines().filter(l -> l.contains("메일 큐가 넘쳐 버렸습니다")).toList();
				assertThat(warns).hasSize(3);
				assertThat(warns.get(0)).contains("WARN").endsWith("메일 큐가 넘쳐 버렸습니다: 종류 account_created");
				assertThat(warns.get(1)).endsWith("종류 password_reset_forced");
				assertThat(warns.get(2)).endsWith("종류 password_reset");
				assertThat(out.getAll()).doesNotContain(c);

				held.release();
				held.await(a, WAIT);
				held.await(b, WAIT);
			}
			finally {
				held.release();
				if (ctx != null) {
					ctx.close();
				}
			}
		}
	}

	@Test
	void 보낼_때_메일_설정이_없으면_편지를_만들지_않고_관리자_종류만_other_행() throws Exception {
		try {
			f.sql("DELETE FROM settings WHERE key LIKE 'mail.%'");
			long before = smtp.connections();
			long anonymous = count("SELECT count(*) FROM operation_logs WHERE summary = ?", "password_reset other");
			AtomicInteger calls = new AtomicInteger();
			UUID x = UUID.randomUUID();
			String to = email();
			queue.enqueue(Kind.PASSWORD_RESET, null, site -> {
				calls.incrementAndGet();
				return Optional.of(letter(UUID.randomUUID(), to));
			});
			queue.enqueue(Kind.ACCOUNT_CREATED, x, site -> {
				calls.incrementAndGet();
				return Optional.of(letter(x, to));
			});
			// 설정이 없으면 장벽이 서지 않는다(해석 6) — FIFO 의 뒤 일감이 남긴 행을 상한 있게 기다린다
			long end = System.nanoTime() + WAIT.toNanos();
			while (rows(x) == 0) {
				assertThat(System.nanoTime()).as("account_created other 행을 기다림").isLessThan(end);
				Thread.sleep(20);
			}
			assertThat(count("SELECT count(*) FROM operation_logs WHERE target_id = ? AND summary = 'account_created other'",
					x.toString())).isEqualTo(1);
			assertThat(calls).hasValue(0);
			assertThat(smtp.connections()).isEqualTo(before);
			assertThat(count("SELECT count(*) FROM operation_logs WHERE summary = ?", "password_reset other"))
				.isEqualTo(anonymous);
		}
		finally {
			f.mail(smtp.port());
		}
	}

	@Test
	void 일감이_던져도_다음_일감은_보내고_스택과_주소가_출력되지_않는다(CapturedOutput out) throws Exception {
		String thrower = email();
		String to = email();
		UUID id = UUID.randomUUID();
		queue.enqueue(Kind.ACCOUNT_CREATED, id, site -> {
			throw new IllegalStateException("throwing-" + thrower);
		});
		queue.enqueue(Kind.ACCOUNT_CREATED, id, site -> Optional.of(letter(id, to)));
		f.drainMail();
		smtp.await(to, Duration.ofSeconds(1));
		List<String> lines = out.getAll().lines().filter(l -> l.contains("메일 일감이 실패했습니다")).toList();
		assertThat(lines).hasSize(1);
		assertThat(lines.get(0)).contains("ERROR").endsWith("메일 일감이 실패했습니다: 종류 account_created");
		assertThat(out.getAll()).doesNotContain("throwing-").doesNotContain(thrower).doesNotContain("at dev.ondolithj");
	}

	@Test
	void Boot_applicationTaskExecutor_빈이_남는다() {
		assertThat(f.ctx.containsBean("applicationTaskExecutor")).isTrue();
	}

	@Test
	void 컨텍스트를_닫으면_대기_일감을_버리고_교환_마감_안에_끝난다() throws Exception {
		try (FakeSmtp held = FakeSmtp.start(new FakeSmtp.Script().holdGreeting())) {
			ConfigurableApplicationContext ctx = second("--ondolithj.mail.exchange-timeout=2s");
			try {
				f.mail(held.port());
				long before = senders();
				MailQueue q = ctx.getBean(MailQueue.class);
				for (int i = 0; i < 3; i++) {
					String to = email();
					q.enqueue(Kind.ACCOUNT_CREATED, UUID.randomUUID(), site -> Optional.of(letter(UUID.randomUUID(), to)));
				}
				awaitConnections(held, 1);
				assertThat(senders()).isEqualTo(before + 1);
				assertTimeoutPreemptively(Duration.ofSeconds(5), ctx::close);
				// 발송 스레드가 끝났다(종료가 큐를 버리고 기다렸다) — 버리지 않으면 마감 뒤 재시도로 살아 있다
				long end = System.nanoTime() + Duration.ofSeconds(1).toNanos();
				while (senders() > before && System.nanoTime() < end) {
					Thread.sleep(20);
				}
				assertThat(senders()).isEqualTo(before);
				assertThat(held.connections()).isEqualTo(1);
			}
			finally {
				held.release();
				ctx.close();
			}
		}
	}

	@Test
	void Letter_의_toString_은_주소와_본문을_가린다() {
		UUID id = UUID.randomUUID();
		String s = new Letter(id, "hidden@ondolith.test", "제목-가림", "본문-가림").toString();
		assertThat(s).contains(id.toString())
			.doesNotContain("hidden@ondolith.test")
			.doesNotContain("제목-가림")
			.doesNotContain("본문-가림");
	}
}
