package dev.ondolithj.account;

import dev.ondolithj.auth.RateLimitProperties;
import dev.ondolithj.auth.RateLimiter;
import dev.ondolithj.mail.MailLinks;
import dev.ondolithj.mail.MailQueue;
import dev.ondolithj.mail.MailSettings;
import dev.ondolithj.mail.MailTexts;
import dev.ondolithj.shared.AuthSettings;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 이메일 확인 토큰의 수명(1-E 스펙 6.2·7.5, 16절 N-27): 발급·읽기 검사·소모와 확인 편지. 재설정 토큰과 같은 모양(43자, SHA-256 만
 * 저장, DB 시계)이고 표와 만료만 다르다. 이 토큰만으로는 비밀번호를 정할 수 없다 — 확인은 지금 비밀번호가 맞은 뒤에만 부른다.
 * A-402 비활성화·P-109 는 이 표를 지우지 않는다(재활성화 뒤 살아나도 지금 비밀번호가 맞아야 한다). 탈퇴(P-110)는 {@link #revoke} 로 지운다.
 */
@Component
public class EmailVerification {

	public static final int HOURS = 24;

	private static final String DELETE = "DELETE FROM email_verification_tokens WHERE user_id = ?";

	private static final String INSERT = "INSERT INTO email_verification_tokens (user_id, token_hash, expires_at) "
			+ "VALUES (?, ?, now() + interval '" + HOURS + " hours')";

	// 「가입 확인」 일감의 조건(6.3): 그 사이 P-105 로 확인했거나, 강제 재설정으로 비었거나, 비활성이면 발급하지 않는다
	private static final String FIND = "SELECT id, email FROM users "
			+ "WHERE id = ? AND is_active AND email_verified_at IS NULL AND password_hash <> ''";

	private static final String CHECK = """
			SELECT u.id, u.email FROM email_verification_tokens t JOIN users u ON u.id = t.user_id
			WHERE t.token_hash = ? AND t.used_at IS NULL AND t.expires_at > now() AND u.is_active""";

	private static final String CONSUME = """
			UPDATE email_verification_tokens SET used_at = now()
			WHERE token_hash = ? AND used_at IS NULL AND expires_at > now() RETURNING user_id""";

	// 기준 시각·해시는 건드리지 않는다 — 자격증명이 바뀌지 않는다(6.2.4 P-112 행)
	private static final String VERIFY = "UPDATE users SET email_verified_at = COALESCE(email_verified_at, now()), "
			+ "updated_at = now() WHERE id = ? AND is_active";

	/** 읽기 검사가 찾은 계정. {@code toString} 은 id 만 보인다(주소 가림). */
	public record Verifying(UUID id, String email) {

		@Override
		public String toString() {
			return "Verifying[id=" + id + "]";
		}
	}

	private record Account(UUID id, String email) {
	}

	private final JdbcClient jdbc;

	private final TransactionTemplate tx;

	private final MailLinks links;

	private final MailQueue queue;

	private final MailSettings mail;

	private final RateLimiter hourly;

	private final RateLimitProperties limits;

	EmailVerification(JdbcClient jdbc, TransactionTemplate tx, MailLinks links, MailQueue queue, MailSettings mail,
			@Qualifier("hourlyLimiter") RateLimiter hourly, RateLimitProperties limits) {
		this.jdbc = jdbc;
		this.tx = tx;
		this.links = links;
		this.queue = queue;
		this.mail = mail;
		this.hourly = hourly;
		this.limits = limits;
	}

	/**
	 * 로그인 403 갈래(1-E 스펙 7.3): 대조가 맞은 미확인 계정에서만 부른다. 인증 켬이면 늘 참이다 — 메일·버킷은 확인 메일을 다시 보내는지만
	 * 가른다(계획 R-2). 메일이 없으면 버킷을 태우지 않는다. 메일 상태를 403 조건에 넣으면 메일이 사라질 때 C-1 이 다시 열린다(7.6).
	 */
	public boolean loginBlocked(UUID userId) {
		if (!AuthSettings.read(jdbc).verificationRequired()) {
			return false;
		}
		if (mail.configured() && hourly.hit("verify-resend:" + userId, limits.verifyResendPerHour()).allowed()) {
			send(userId);
		}
		return true;
	}

	/** 그 사용자의 이전 확인 토큰을 지우고 새 토큰을 넣는다(한 트랜잭션) — 사용자당 행이 하나를 넘지 않는다. */
	public String issue(UUID userId) {
		String token = PasswordReset.newToken();
		tx.executeWithoutResult(s -> {
			jdbc.sql(DELETE).param(userId).update();
			jdbc.sql(INSERT).params(userId, PasswordReset.hash(token)).update();
		});
		return token;
	}

	/** 탈퇴(3-J PJ-1)가 비활성화와 같은 트랜잭션에서 부른다 — 다시 켤 때 옛 링크가 살아나지 않게. */
	public void revoke(UUID userId) {
		jdbc.sql(DELETE).param(userId).update();
	}

	/** 「가입 확인」 일감의 발송 스레드: 활성 ∧ 인증 시각 NULL ∧ 비밀번호 있음일 때만 발급한다. 아니면 빈 값. */
	public Optional<PasswordReset.Issued> issueFor(UUID userId) {
		return jdbc.sql(FIND).param(userId).query(Account.class).optional()
			.map(a -> new PasswordReset.Issued(a.id(), a.email(), issue(a.id())));
	}

	/**
	 * 「가입 확인」 일감(6.3)을 넣는다. 발급은 발송 스레드가 한다. 익명 일감이라 target 이 없다 — 보낼 때 메일 설정이 없어도 작업 로그
	 * 행을 남기지 않는다(1-E3 계획 R-3, T24).
	 */
	public void send(UUID userId) {
		queue.enqueue(MailQueue.Kind.SIGNUP_VERIFY, null,
				site -> issueFor(userId).map(i -> letter(i.userId(), i.email(), i.token(), site)));
	}

	/** 읽기만 한다(P-112 의 앞 검사, BCrypt 앞). 형식이 틀리면 해시하지 않는다. */
	public Optional<Verifying> check(String token) {
		if (!PasswordReset.wellFormed(token)) {
			return Optional.empty();
		}
		return jdbc.sql(CHECK).param(PasswordReset.hash(token)).query(Verifying.class).optional();
	}

	/** 소모 → 인증 시각 {@code COALESCE} 를 한 트랜잭션에서 한다(6.2.4 P-112 행). 어느 쪽이든 0행이면 되돌리고 거짓. */
	public boolean confirm(String token) {
		if (!PasswordReset.wellFormed(token)) {
			return false;
		}
		return Boolean.TRUE.equals(tx.execute(s -> {
			Optional<UUID> id = jdbc.sql(CONSUME).param(PasswordReset.hash(token)).query(UUID.class).optional();
			if (id.isEmpty() || jdbc.sql(VERIFY).param(id.get()).update() == 0) {
				s.setRollbackOnly();
				return false;
			}
			return true;
		}));
	}

	/** 8절 7번. 만료 숫자는 {@link #HOURS} 한 곳에서 온다. {@code to} 는 저장된 주소다. */
	public MailQueue.Letter letter(UUID userId, String to, String token, String siteName) {
		MailTexts.Text t = MailTexts.signupVerify(siteName, links.link("/verify", token),
				links.link("/password/reset", null), HOURS);
		return new MailQueue.Letter(userId, to, t.subject(), t.body());
	}
}
