package dev.ondolithj.account;

import dev.ondolithj.auth.ActorQuery;
import dev.ondolithj.mail.MailLinks;
import dev.ondolithj.mail.MailQueue;
import dev.ondolithj.mail.MailTexts;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 재설정 링크의 수명(1-E 스펙 6.2): 발급·읽기 검사·소모와 그에 묶인 비밀번호 쓰기. 원문은 32바이트 난수(43자)이고 DB 에는 SHA-256 만
 * 둔다. 만료는 DB 시계 하나로 잰다. 실패 사유(불일치·만료·사용됨·비활성)는 모두 빈 값 하나다 — 부르는 쪽이 같은 응답을 낸다.
 */
@Component
public class PasswordReset {

	public static final int MINUTES = 30;

	private static final SecureRandom RANDOM = new SecureRandom();

	private static final Pattern FORM = Pattern.compile("[A-Za-z0-9_-]{43}");

	private static final String DELETE = "DELETE FROM password_reset_tokens WHERE user_id = ?";

	private static final String INSERT = "INSERT INTO password_reset_tokens (user_id, token_hash, expires_at) "
			+ "VALUES (?, ?, now() + interval '" + MINUTES + " minutes')";

	private static final String CHECK = """
			SELECT t.user_id FROM password_reset_tokens t JOIN users u ON u.id = t.user_id
			WHERE t.token_hash = ? AND t.used_at IS NULL AND t.expires_at > now() AND u.is_active""";

	private static final String CONSUME = """
			UPDATE password_reset_tokens SET used_at = now()
			WHERE token_hash = ? AND used_at IS NULL AND expires_at > now() RETURNING user_id""";

	private static final String SET_PASSWORD = """
			UPDATE users SET password_hash = ?,
			    sessions_valid_from = GREATEST(now(), sessions_valid_from + interval '1 microsecond'),
			    email_verified_at = COALESCE(email_verified_at, now()), updated_at = now()
			WHERE id = ? AND is_active
			RETURNING email""";

	private static final String FIND = "SELECT id, email FROM users WHERE email = ? AND is_active FOR SHARE";

	private static final String FIND_SIGNUP = "SELECT id, email FROM users WHERE id = ? AND is_active AND password_hash = '' FOR SHARE";

	// R6 를 쓰기 문장에서 다시 본다 — 처리기의 판정 뒤 대상이 보유자가 되는 틈(6.8). 기준 시각은 앞으로만
	private static final String FORCE = "UPDATE users u SET password_hash = '', "
			+ "sessions_valid_from = GREATEST(now(), u.sessions_valid_from + interval '1 microsecond'), updated_at = now() "
			+ "WHERE u.id = ? AND (? OR NOT " + ActorQuery.HOLDS_SUPERUSER + ") RETURNING u.email, u.is_active";

	private static final String CREATE = """
			INSERT INTO users (email, display_name, password_hash, email_verified_at) VALUES (?, ?, '', now())
			RETURNING id, email""";

	/** P-104 발송 스레드가 발급한 것. {@code toString} 은 id 만 보인다(주소·토큰 가림). */
	public record Issued(UUID userId, String email, String token) {

		@Override
		public String toString() {
			return "Issued[userId=" + userId + "]";
		}
	}

	private record Account(UUID id, String email) {
	}

	private record Target(String email, boolean isActive) {
	}

	/** 강제 재설정의 결과. 비활성이면 {@code token} 은 null(메일을 보내지 않는다). {@code toString} 은 active 만 보인다. */
	public record Forced(String email, boolean active, String token) {

		@Override
		public String toString() {
			return "Forced[active=" + active + "]";
		}
	}

	/** 링크 방식으로 만든 계정. {@code email} 은 저장된 값이다(1-E2 계획 해석 5). {@code toString} 은 id 만 보인다. */
	public record NewAccount(UUID id, String email, String token) {

		@Override
		public String toString() {
			return "NewAccount[id=" + id + "]";
		}
	}

	/** P-105 가 바꾼 계정 — 작업 로그의 주체(id·이메일 스냅샷)다. */
	public record Completed(UUID id, String email) {
	}

	private final JdbcClient jdbc;

	private final TransactionTemplate tx;

	private final MailLinks links;

	PasswordReset(JdbcClient jdbc, TransactionTemplate tx, MailLinks links) {
		this.jdbc = jdbc;
		this.tx = tx;
		this.links = links;
	}

	static String newToken() {
		byte[] b = new byte[32];
		RANDOM.nextBytes(b);
		return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
	}

	static boolean wellFormed(String token) {
		return token != null && FORM.matcher(token).matches();
	}

	static byte[] hash(String token) {
		try {
			return MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.US_ASCII));
		}
		catch (NoSuchAlgorithmException e) {
			throw new IllegalStateException("SHA-256 을 쓸 수 없다", e);
		}
	}

	/**
	 * 그 사용자의 이전 토큰을 지우고 새 토큰을 넣는다 — 사용자당 행이 하나를 넘지 않는다. 부른 쪽 트랜잭션이 있으면 거기에 합류한다.
	 * ponytail: 같은 사용자의 발급 둘이 동시에 오면 지우기·넣기가 엇갈려 둘 다 살아남을 수 있다. 둘 다 주인의 메일함으로 가고 형제는
	 * complete 가 지운다(6.2.2). 막아야 하면 사용자 행을 잠근다.
	 */
	public String issue(UUID userId) {
		String token = newToken();
		tx.executeWithoutResult(s -> {
			revoke(userId);
			jdbc.sql(INSERT).params(userId, hash(token)).update();
		});
		return token;
	}

	/**
	 * P-104 의 발송 스레드: 활성 계정이면 발급한다. 사용자 행을 FOR SHARE 로 읽어, 읽은 뒤 온 비활성화가 발급 커밋을 기다렸다가 같은
	 * 트랜잭션에서 토큰을 지우게 한다(1-E2 계획 해석 26). 없음·비활성은 빈 값.
	 */
	public Optional<Issued> issueFor(String email) {
		return tx.execute(s -> jdbc.sql(FIND).param(email).query(Account.class).optional()
			.map(a -> new Issued(a.id(), a.email(), issue(a.id()))));
	}

	/**
	 * 가입 링크 일감의 발송 스레드(6.3, N-24): 활성이고 비밀번호가 빈 계정이면 발급한다. 그 사이 P-104 로 비밀번호를 정했거나
	 * 비활성이면 빈 값. 사용자 행을 FOR SHARE 로 읽는 이유는 {@link #issueFor} 와 같다(1-E3 계획 해석 7).
	 */
	public Optional<Issued> issueForSignup(UUID userId) {
		return tx.execute(s -> jdbc.sql(FIND_SIGNUP).param(userId).query(Account.class).optional()
			.map(a -> new Issued(a.id(), a.email(), issue(a.id()))));
	}

	/**
	 * A-402 링크 방식 생성(6.2.4 생성 행): 빈 해시 사용자 INSERT 와 토큰 발급을 한 트랜잭션에서 한다. 이메일 중복은
	 * {@code DuplicateKeyException} 이 그대로 나간다(먼저 세지 않는다 — UNIQUE 가 막는다).
	 */
	public NewAccount create(String email, String displayName) {
		return tx.execute(s -> {
			Account a = jdbc.sql(CREATE).params(email, displayName).query(Account.class).single();
			return new NewAccount(a.id(), a.email(), issue(a.id()));
		});
	}

	/**
	 * A-402 강제 재설정(6.2.4): 해시 비우기·기준 시각 옮기기 → 토큰 늘 지우기 → 활성이면 새 토큰을 한 트랜잭션에서 한다. 쓰기가 0행이면
	 * (없음·R6) 빈 값이고 아무것도 바꾸지 않는다 — 부르는 쪽이 둘을 가른다.
	 */
	public Optional<Forced> force(UUID target, boolean requesterSuperuser) {
		return tx.execute(s -> jdbc.sql(FORCE).params(target, requesterSuperuser).query(Target.class).optional().map(t -> {
			// 비활성 대상도 지운다 — 재활성화 뒤 옛 링크가 살아나지 않게(6.8)
			revoke(target);
			// 회수는 소셜 연결도 끊는다 — 남기면 탈취한 소셜 계정으로 다시 들어온다(소셜 로그인 스펙)
			jdbc.sql("DELETE FROM social_accounts WHERE user_id = ?").param(target).update();
			return new Forced(t.email(), t.isActive(), t.isActive() ? issue(target) : null);
		}));
	}

	public void revoke(UUID userId) {
		jdbc.sql(DELETE).param(userId).update();
	}

	/** 읽기만 한다(옮기기와 P-105 의 앞 검사). 형식이 틀리면 해시하지 않는다. */
	public Optional<UUID> check(String token) {
		if (!wellFormed(token)) {
			return Optional.empty();
		}
		return jdbc.sql(CHECK).param(hash(token)).query(UUID.class).optional();
	}

	/**
	 * 소모 → 비밀번호 쓰기 → 그 사용자의 남은 토큰 지우기를 한 트랜잭션에서 한다(6.2.4 P-105 행). 쓰기가 0행이면(비활성) 되돌려 토큰이
	 * 살아남는다. passwordHash 는 부른 쪽이 트랜잭션 밖에서 미리 만든다(행 잠금을 BCrypt 시간만큼 쥐지 않게).
	 */
	public Optional<Completed> complete(String token, String passwordHash) {
		if (!wellFormed(token)) {
			return Optional.empty();
		}
		return tx.execute(s -> {
			Optional<UUID> id = jdbc.sql(CONSUME).param(hash(token)).query(UUID.class).optional();
			if (id.isEmpty()) {
				return Optional.empty();
			}
			Optional<String> email = jdbc.sql(SET_PASSWORD).params(passwordHash, id.get()).query(String.class).optional();
			if (email.isEmpty()) {
				s.setRollbackOnly();
				return Optional.empty();
			}
			revoke(id.get());
			return Optional.of(new Completed(id.get(), email.get()));
		});
	}

	/**
	 * 재설정 표의 편지(3·4·5번과 가입 링크 1번)는 모두 여기서 만든다 — 만료 숫자가 {@link #MINUTES} 한 곳에서 온다(5.2).
	 * {@code to} 는 부르는 쪽이 넘기는 저장된 주소다(1-E2 계획 해석 5). 가입 확인·가입 시도 알림은 이 표의 편지가 아니다.
	 */
	public MailQueue.Letter letter(MailQueue.Kind kind, UUID userId, String to, String token, String siteName) {
		URI link = links.link("/password/new", token);
		URI resetPage = links.link("/password/reset", null);
		MailTexts.Text t = switch (kind) {
			case PASSWORD_RESET -> MailTexts.passwordReset(siteName, link, resetPage, MINUTES);
			case PASSWORD_RESET_FORCED -> MailTexts.passwordResetForced(siteName, link, resetPage, MINUTES);
			case ACCOUNT_CREATED -> MailTexts.accountCreated(siteName, link, resetPage, MINUTES);
			case SIGNUP_LINK -> MailTexts.signupLink(siteName, link, resetPage, MINUTES);
			case SIGNUP_EXISTS, SIGNUP_VERIFY -> throw new IllegalArgumentException("재설정 표의 편지가 아니다: " + kind.key());
		};
		return new MailQueue.Letter(userId, to, t.subject(), t.body());
	}
}
