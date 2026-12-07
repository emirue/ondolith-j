package dev.ondolithj.account;

import static org.assertj.core.api.Assertions.assertThat;

import dev.ondolithj.auth.AuthFixture;
import dev.ondolithj.mail.MailQueue.Letter;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;

/** 확인 토큰의 발급·읽기 검사·소모(1-E 스펙 6.2·7.5, N-27). 빈을 직접 부른다 — HTTP 경로는 P-112 시험이 본다. */
class EmailVerificationTest {

	static final AtomicInteger SEQ = new AtomicInteger();

	static AuthFixture f;

	static EmailVerification verification;

	static PasswordReset reset;

	static JdbcClient app;

	@BeforeAll
	static void start() throws Exception {
		f = new AuthFixture().start(false);
		verification = f.ctx.getBean(EmailVerification.class);
		reset = f.ctx.getBean(PasswordReset.class);
		app = f.ctx.getBean(JdbcClient.class);
	}

	@AfterAll
	static void stop() {
		f.close();
	}

	static String email(int n) {
		return "verify" + n + "@ondolith.test";
	}

	/** 비밀번호 방식 가입 직후의 모양: 활성·해시 있음·인증 시각 NULL. */
	static UUID unverified() throws Exception {
		UUID id = f.user(email(SEQ.incrementAndGet()));
		f.sql("UPDATE users SET email_verified_at = NULL WHERE id = ?", id);
		return id;
	}

	static long tokens(UUID id) {
		return app.sql("SELECT count(*) FROM email_verification_tokens WHERE user_id = ?").param(id).query(Long.class)
			.single();
	}

	static boolean is(String sql, UUID id) {
		return app.sql(sql).param(id).query(Boolean.class).single();
	}

	static OffsetDateTime validFrom(UUID id) {
		return app.sql("SELECT sessions_valid_from FROM users WHERE id = ?").param(id).query(OffsetDateTime.class).single();
	}

	static String passwordHash(UUID id) {
		return app.sql("SELECT password_hash FROM users WHERE id = ?").param(id).query(String.class).single();
	}

	@Test
	void 확인_토큰은_43자이고_확인_표_어느_칸에도_원문이_없다() throws Exception {
		UUID id = unverified();
		String t = verification.issue(id);
		assertThat(t).matches("^[A-Za-z0-9_-]{43}$");
		assertThat(app.sql("SELECT row_to_json(t)::text FROM email_verification_tokens t").query(String.class).list())
			.isNotEmpty()
			.noneMatch(row -> row.contains(t));
		byte[] stored = app.sql("SELECT token_hash FROM email_verification_tokens WHERE user_id = ?").param(id)
			.query(byte[].class).single();
		assertThat(stored).isEqualTo(MessageDigest.getInstance("SHA-256").digest(t.getBytes(StandardCharsets.US_ASCII)));
	}

	@Test
	void 재발급하면_이전_확인_토큰은_무효이고_행은_하나() throws Exception {
		UUID id = unverified();
		List<String> issued = new ArrayList<>();
		for (int i = 0; i < 10; i++) {
			issued.add(verification.issue(id));
		}
		assertThat(tokens(id)).isEqualTo(1);
		for (int i = 0; i < 9; i++) {
			assertThat(verification.check(issued.get(i))).as("%d번째", i + 1).isEmpty();
		}
		assertThat(verification.check(issued.get(9))).contains(new EmailVerification.Verifying(id, emailOf(id)));
	}

	static String emailOf(UUID id) {
		return app.sql("SELECT email FROM users WHERE id = ?").param(id).query(String.class).single();
	}

	@Test
	void 만료는_24시간이고_30초_전은_되고_1초_뒤는_무효_DB_시계() throws Exception {
		UUID id = unverified();
		String t = verification.issue(id);
		// 발급과 같은 트랜잭션의 now() 라 정확히 24시간이다
		assertThat(is("SELECT expires_at - created_at = interval '24 hours' FROM email_verification_tokens WHERE user_id = ?",
				id)).isTrue();
		f.sql("UPDATE email_verification_tokens SET expires_at = now() + interval '30 seconds' WHERE user_id = ?", id);
		assertThat(verification.check(t)).isPresent();
		f.sql("UPDATE email_verification_tokens SET expires_at = now() - interval '1 second' WHERE user_id = ?", id);
		assertThat(verification.check(t)).isEmpty();
		assertThat(verification.confirm(t)).isFalse();
		assertThat(is("SELECT email_verified_at IS NULL FROM users WHERE id = ?", id)).isTrue();
	}

	@Test
	void 확인은_한_번만이고_인증_시각은_비었을_때만_채우고_기준_시각과_해시는_그대로() throws Exception {
		UUID id = unverified();
		OffsetDateTime before = validFrom(id);
		String hash = passwordHash(id);
		String t = verification.issue(id);
		assertThat(verification.confirm(t)).isTrue();
		assertThat(is("SELECT email_verified_at IS NOT NULL FROM users WHERE id = ?", id)).isTrue();
		assertThat(validFrom(id)).isEqualTo(before);
		assertThat(passwordHash(id)).isEqualTo(hash);
		assertThat(verification.confirm(t)).isFalse();
		assertThat(verification.check(t)).isEmpty();

		UUID verified = unverified();
		f.sql("UPDATE users SET email_verified_at = '2026-01-02T03:04:05Z' WHERE id = ?", verified);
		assertThat(verification.confirm(verification.issue(verified))).isTrue();
		assertThat(is("SELECT email_verified_at = timestamptz '2026-01-02T03:04:05Z' FROM users WHERE id = ?", verified))
			.isTrue();
	}

	/** T5: 소모 문장 하나가 원자적이다 — 같은 토큰의 두 확인 중 하나만 참이다. */
	@Test
	void 같은_토큰으로_동시에_두_번_확인하면_참은_하나() throws Exception {
		for (int round = 0; round < 5; round++) {
			String t = verification.issue(unverified());
			CountDownLatch go = new CountDownLatch(1);
			List<CompletableFuture<Boolean>> both = new ArrayList<>();
			for (int i = 0; i < 2; i++) {
				both.add(CompletableFuture.supplyAsync(() -> {
					try {
						go.await();
					}
					catch (InterruptedException e) {
						throw new IllegalStateException(e);
					}
					return verification.confirm(t);
				}));
			}
			go.countDown();
			long trues = 0;
			for (CompletableFuture<Boolean> b : both) {
				if (b.get(10, TimeUnit.SECONDS)) {
					trues++;
				}
			}
			assertThat(trues).as("%d번째", round + 1).isEqualTo(1);
		}
	}

	@Test
	void 비활성_계정의_확인_토큰은_읽기_검사가_무효이고_확인되지_않는다() throws Exception {
		UUID id = unverified();
		String t = verification.issue(id);
		assertThat(verification.check(t)).isPresent();
		f.sql("UPDATE users SET is_active = false WHERE id = ?", id);
		assertThat(verification.check(t)).isEmpty();
		assertThat(verification.confirm(t)).isFalse();
		// 사용자 쓰기가 0행이면 되돌린다 — 토큰 행이 그대로 남는다(비활성화는 확인 표를 지우지 않는다, N-27)
		assertThat(is("SELECT used_at IS NULL FROM email_verification_tokens WHERE user_id = ?", id)).isTrue();
		assertThat(is("SELECT email_verified_at IS NULL FROM users WHERE id = ?", id)).isTrue();
	}

	/** E3-3: 「가입 확인」 일감은 활성 ∧ 인증 시각 NULL ∧ 비밀번호 있음일 때만 발급한다(6.3). */
	@Test
	void 확인_발급은_활성_미인증_비밀번호_있는_계정에만() throws Exception {
		UUID ok = unverified();
		PasswordReset.Issued issued = verification.issueFor(ok).orElseThrow();
		assertThat(issued.userId()).isEqualTo(ok);
		assertThat(issued.email()).isEqualTo(emailOf(ok));
		assertThat(verification.check(issued.token())).isPresent();

		UUID verified = f.user(email(SEQ.incrementAndGet()));
		UUID emptyHash = unverified();
		f.sql("UPDATE users SET password_hash = '' WHERE id = ?", emptyHash);
		UUID inactive = unverified();
		f.sql("UPDATE users SET is_active = false WHERE id = ?", inactive);
		for (UUID id : List.of(verified, emptyHash, inactive, UUID.randomUUID())) {
			assertThat(verification.issueFor(id)).as("%s", id).isEmpty();
			assertThat(tokens(id)).as("%s", id).isZero();
		}
	}

	/** N-27: 확인 토큰이 P-105 에서 통하면 비밀번호를 정하는 링크가 된다. 반대도 받지 않는다. */
	@Test
	void 확인_표와_재설정_표는_서로의_토큰을_받지_않는다() throws Exception {
		UUID id = unverified();
		String verify = verification.issue(id);
		String resetToken = reset.issue(id);
		assertThat(reset.check(verify)).isEmpty();
		assertThat(reset.complete(verify, "reset-hash-not-real")).isEmpty();
		assertThat(verification.check(resetToken)).isEmpty();
		assertThat(verification.confirm(resetToken)).isFalse();
		assertThat(reset.check(resetToken)).contains(id);
		assertThat(verification.check(verify)).isPresent();
	}

	/** 8절 7번. 형식(text/plain 한 부분)은 전송이 정한다(SmtpTransportTest) — 여기서는 제목·첫 주소·만료 숫자·가림만 본다. */
	@Test
	void 확인_편지는_text_plain_첫_주소가_verify_링크이고_24시간() {
		String token = PasswordReset.newToken();
		UUID id = UUID.randomUUID();
		String to = email(SEQ.incrementAndGet());
		Letter l = verification.letter(id, to, token, "편지 사이트");
		assertThat(l.userId()).isEqualTo(id);
		assertThat(l.to()).isEqualTo(to);
		assertThat(l.subject()).isEqualTo("[편지 사이트] 이메일 주소를 확인하세요");
		assertThat(l.body().lines().filter(x -> x.contains("http")).toList())
			.containsExactly("http://site.ondolith.test/verify#" + token, "http://site.ondolith.test/password/reset");
		assertThat(l.body()).contains(EmailVerification.HOURS + "시간").doesNotContain("<");
		assertThat(l.toString()).doesNotContain(token).doesNotContain(to);
	}
}
