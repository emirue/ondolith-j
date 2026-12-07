package dev.ondolithj.account;

import static org.assertj.core.api.Assertions.assertThat;

import dev.ondolithj.auth.AuthFixture;
import dev.ondolithj.mail.MailQueue.Kind;
import dev.ondolithj.mail.MailQueue.Letter;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.security.MessageDigest;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;

/** 재설정 토큰의 발급·읽기 검사·소모(1-E 스펙 6.2). 빈을 직접 부른다 — HTTP 경로는 P-104·P-105 시험이 본다. */
class PasswordResetTest {

	static final AtomicInteger SEQ = new AtomicInteger();

	static AuthFixture f;

	static PasswordReset reset;

	static JdbcClient app;

	@BeforeAll
	static void start() throws Exception {
		f = new AuthFixture().start(false);
		reset = f.ctx.getBean(PasswordReset.class);
		app = f.ctx.getBean(JdbcClient.class);
	}

	@AfterAll
	static void stop() {
		f.close();
	}

	static UUID user() throws Exception {
		return f.user(email(SEQ.incrementAndGet()));
	}

	static String email(int n) {
		return "reset" + n + "@ondolith.test";
	}

	static long tokens(UUID id) {
		return app.sql("SELECT count(*) FROM password_reset_tokens WHERE user_id = ?").param(id).query(Long.class).single();
	}

	static String passwordHash(UUID id) {
		return app.sql("SELECT password_hash FROM users WHERE id = ?").param(id).query(String.class).single();
	}

	static OffsetDateTime validFrom(UUID id) {
		return app.sql("SELECT sessions_valid_from FROM users WHERE id = ?").param(id).query(OffsetDateTime.class).single();
	}

	static boolean is(String sql, UUID id) {
		return app.sql(sql).param(id).query(Boolean.class).single();
	}

	@Test
	void 토큰은_43자_URL_안전_글자이고_DB_어느_칸에도_원문이_없다() throws Exception {
		UUID id = user();
		String t = reset.issue(id);
		assertThat(t).matches("^[A-Za-z0-9_-]{43}$");
		assertThat(app.sql("SELECT row_to_json(t)::text FROM password_reset_tokens t").query(String.class).list())
			.isNotEmpty()
			.noneMatch(row -> row.contains(t));
		byte[] stored = app.sql("SELECT token_hash FROM password_reset_tokens WHERE user_id = ?").param(id).query(byte[].class).single();
		assertThat(stored).isEqualTo(MessageDigest.getInstance("SHA-256").digest(t.getBytes(StandardCharsets.US_ASCII)));
	}

	@Test
	void 새로_발급하면_이전_토큰은_무효_열_번_발급해도_행은_하나() throws Exception {
		UUID id = user();
		List<String> issued = new ArrayList<>();
		for (int i = 0; i < 10; i++) {
			issued.add(reset.issue(id));
		}
		assertThat(tokens(id)).isEqualTo(1);
		for (int i = 0; i < 9; i++) {
			assertThat(reset.check(issued.get(i))).as("%d번째", i + 1).isEmpty();
		}
		assertThat(reset.check(issued.get(9))).contains(id);
	}

	@Test
	void 만료_30초_전은_되고_1초_뒤는_무효_DB_시계() throws Exception {
		UUID id = user();
		String t = reset.issue(id);
		// 발급과 같은 트랜잭션의 now() 라 정확히 30분이다
		assertThat(is("SELECT expires_at - created_at = interval '30 minutes' FROM password_reset_tokens WHERE user_id = ?", id))
			.isTrue();
		f.sql("UPDATE password_reset_tokens SET expires_at = now() + interval '30 seconds' WHERE user_id = ?", id);
		assertThat(reset.check(t)).contains(id);
		f.sql("UPDATE password_reset_tokens SET expires_at = now() - interval '1 second' WHERE user_id = ?", id);
		assertThat(reset.check(t)).isEmpty();
		assertThat(reset.complete(t, "reset-hash-not-real")).isEmpty();
	}

	@Test
	void 비활성_계정의_토큰은_읽기_검사가_무효() throws Exception {
		UUID id = user();
		String t = reset.issue(id);
		assertThat(reset.check(t)).contains(id);
		f.sql("UPDATE users SET is_active = false WHERE id = ?", id);
		assertThat(reset.check(t)).isEmpty();
	}

	@Test
	void 사용자_갱신을_실패시키면_토큰이_소모되지_않는다() throws Exception {
		UUID id = user();
		String before = passwordHash(id);
		String t = reset.issue(id);
		f.sql("UPDATE users SET is_active = false WHERE id = ?", id);
		assertThat(reset.complete(t, "reset-hash-not-real")).isEmpty();
		assertThat(is("SELECT used_at IS NULL FROM password_reset_tokens WHERE user_id = ?", id)).isTrue();
		assertThat(passwordHash(id)).isEqualTo(before);
	}

	@Test
	void 완료는_한_번만이고_해시_기준_시각을_바꾸고_인증_시각은_비었을_때만_채운다() throws Exception {
		int n = SEQ.incrementAndGet();
		UUID id = f.user(email(n));
		f.sql("UPDATE users SET email_verified_at = NULL WHERE id = ?", id);
		OffsetDateTime before = validFrom(id);
		assertThat(is("SELECT email_verified_at IS NULL FROM users WHERE id = ?", id)).isTrue();
		String t = reset.issue(id);
		assertThat(reset.complete(t, "reset-hash-not-real-1")).contains(new PasswordReset.Completed(id, email(n)));
		assertThat(passwordHash(id)).isEqualTo("reset-hash-not-real-1");
		assertThat(validFrom(id)).isAfter(before);
		assertThat(is("SELECT email_verified_at IS NOT NULL FROM users WHERE id = ?", id)).isTrue();
		assertThat(reset.complete(t, "reset-hash-not-real-2")).isEmpty();
		assertThat(passwordHash(id)).isEqualTo("reset-hash-not-real-1");

		UUID verified = user();
		f.sql("UPDATE users SET email_verified_at = '2026-01-02T03:04:05Z' WHERE id = ?", verified);
		assertThat(reset.complete(reset.issue(verified), "reset-hash-not-real-3")).isPresent();
		assertThat(is("SELECT email_verified_at = timestamptz '2026-01-02T03:04:05Z' FROM users WHERE id = ?", verified)).isTrue();
	}

	@Test
	void 완료하면_그_사용자의_형제_토큰도_지운다() throws Exception {
		UUID id = user();
		String t1 = reset.issue(id);
		String t2 = PasswordReset.newToken();
		f.sql("INSERT INTO password_reset_tokens (user_id, token_hash, expires_at) VALUES (?, ?, now() + interval '30 minutes')", id,
				PasswordReset.hash(t2));
		assertThat(reset.check(t2)).contains(id);
		assertThat(reset.complete(t1, "reset-hash-not-real")).isPresent();
		assertThat(reset.check(t2)).isEmpty();
		assertThat(tokens(id)).isZero();
	}

	@Test
	void 형식_검사는_43자_URL_안전_글자만() {
		String ok = "Az09_-" + "b".repeat(37);
		assertThat(ok).hasSize(43);
		assertThat(PasswordReset.wellFormed(ok)).isTrue();
		assertThat(PasswordReset.wellFormed(PasswordReset.newToken())).isTrue();
		String cut = ok.substring(1);
		List<String> bad = Arrays.asList(cut, ok + "b", cut + "+", cut + "/", cut + "=", cut + " ", cut + "\n", cut + "é", null,
				"b".repeat(10_000));
		for (int i = 0; i < bad.size(); i++) {
			assertThat(PasswordReset.wellFormed(bad.get(i))).as("%d번째", i).isFalse();
		}
		// 형식이 틀리면 해시하지 않고 빈 값이다(null 을 해시하면 던진다)
		assertThat(reset.check(null)).isEmpty();
		assertThat(reset.check("b".repeat(10_000))).isEmpty();
		assertThat(reset.complete(null, "reset-hash-not-real")).isEmpty();
	}

	@Test
	void 편지는_종류마다_제목과_토큰_링크와_재설정_주소를_싣는다() {
		String token = PasswordReset.newToken();
		// 이 함수가 만드는 재설정 표의 편지 넷(1-E3 계획 R-1). 가입 확인·가입 시도 알림은 EmailVerificationTest·MailTextsTest 가 본다
		for (Kind kind : List.of(Kind.PASSWORD_RESET, Kind.PASSWORD_RESET_FORCED, Kind.ACCOUNT_CREATED, Kind.SIGNUP_LINK)) {
			UUID id = UUID.randomUUID();
			String to = email(SEQ.incrementAndGet());
			Letter l = reset.letter(kind, id, to, token, "편지 사이트");
			assertThat(l.userId()).isEqualTo(id);
			assertThat(l.to()).isEqualTo(to);
			assertThat(l.subject()).startsWith("[편지 사이트] ");
			assertThat(l.body().lines().filter(x -> x.startsWith("http")).toList()).containsExactly(
					"http://site.ondolith.test/password/new#" + token, "http://site.ondolith.test/password/reset");
			assertThat(l.body()).contains(PasswordReset.MINUTES + "분");
			assertThat(l.toString()).doesNotContain(token).doesNotContain(to);
		}
		assertThat(reset.letter(Kind.PASSWORD_RESET, UUID.randomUUID(), "x@ondolith.test", token, "").subject())
			.isEqualTo("비밀번호 재설정");
		assertThat(reset.letter(Kind.PASSWORD_RESET_FORCED, UUID.randomUUID(), "x@ondolith.test", token, "").subject())
			.isEqualTo("비밀번호를 다시 정하세요");
		assertThat(reset.letter(Kind.ACCOUNT_CREATED, UUID.randomUUID(), "x@ondolith.test", token, "").subject())
			.isEqualTo("계정이 만들어졌습니다");
		assertThat(reset.letter(Kind.SIGNUP_LINK, UUID.randomUUID(), "x@ondolith.test", token, "").subject())
			.isEqualTo("가입을 마치려면 비밀번호를 정하세요");
	}

	/** N-24: 가입 링크 일감은 활성이고 비밀번호가 빈 계정에만 발급한다 — 그 사이 P-104 로 정했거나 비활성이면 아무것도 하지 않는다. */
	@Test
	void 가입_링크_발급은_활성이고_비밀번호가_빈_계정에만() throws Exception {
		String email = email(SEQ.incrementAndGet());
		UUID id = f.user(email);
		f.sql("UPDATE users SET password_hash = '', email_verified_at = NULL WHERE id = ?", id);
		PasswordReset.Issued i = reset.issueForSignup(id).orElseThrow();
		assertThat(i.userId()).isEqualTo(id);
		assertThat(i.email()).isEqualTo(email);
		assertThat(reset.check(i.token())).contains(id);

		UUID withPassword = user();
		UUID inactive = user();
		f.sql("UPDATE users SET password_hash = '', is_active = false WHERE id = ?", inactive);
		for (UUID other : List.of(withPassword, inactive, UUID.randomUUID())) {
			assertThat(reset.issueForSignup(other)).as("%s", other).isEmpty();
			assertThat(tokens(other)).as("%s", other).isZero();
		}
	}

	/** 1-E3 계획 해석 7: 비활성화가 발급 트랜잭션 뒤에 오게 한다(issueFor 와 같은 경쟁). */
	@Test
	void 가입_링크_발급은_사용자_행을_FOR_SHARE_로_읽는다() throws Exception {
		UUID id = user();
		f.sql("UPDATE users SET password_hash = '' WHERE id = ?", id);
		try (Connection c = f.db()) {
			c.setAutoCommit(false);
			try (PreparedStatement s = c.prepareStatement("UPDATE users SET updated_at = now() WHERE id = ?")) {
				s.setObject(1, id);
				s.executeUpdate();
			}
			CompletableFuture<Optional<PasswordReset.Issued>> got = CompletableFuture.supplyAsync(() -> reset.issueForSignup(id));
			f.awaitLockWaiters(1);
			assertThat(got).isNotDone();
			c.rollback();
			PasswordReset.Issued i = got.get(10, TimeUnit.SECONDS).orElseThrow();
			assertThat(reset.check(i.token())).contains(id);
		}
	}

	/** 1-E2 계획 해석 26: 비활성화가 발급 트랜잭션 뒤에 오게 한다(발급 뒤 비활성 계정에 산 링크가 남지 않게). */
	@Test
	void issueFor_는_사용자_행을_FOR_SHARE_로_읽는다() throws Exception {
		String email = email(SEQ.incrementAndGet());
		UUID id = f.user(email);
		assertThat(reset.issueFor("none-" + email)).isEmpty();
		try (Connection c = f.db()) {
			c.setAutoCommit(false);
			try (PreparedStatement s = c.prepareStatement("UPDATE users SET updated_at = now() WHERE id = ?")) {
				s.setObject(1, id);
				s.executeUpdate();
			}
			CompletableFuture<Optional<PasswordReset.Issued>> got = CompletableFuture.supplyAsync(() -> reset.issueFor(email));
			f.awaitLockWaiters(1);
			assertThat(got).isNotDone();
			c.rollback();
			PasswordReset.Issued i = got.get(10, TimeUnit.SECONDS).orElseThrow();
			assertThat(i.userId()).isEqualTo(id);
			assertThat(i.email()).isEqualTo(email);
			assertThat(reset.check(i.token())).contains(id);
			assertThat(i.toString()).doesNotContain(i.token()).doesNotContain(email);
		}
		f.sql("UPDATE users SET is_active = false WHERE id = ?", id);
		assertThat(reset.issueFor(email)).isEmpty();
	}
}
