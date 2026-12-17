package dev.ondolithj.siteext;

import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * 문자 인증번호(사이트 확장 스펙 3.3, 원문 internal/applogin). 6자리는 JDK SecureRandom 으로 만들고 SHA-256(번호 NUL 인증번호)만 저장한다. 번호마다 마지막 하나만
 * 두고 새 번호는 틀린 횟수를 0 으로 되돌린다(원문 §11 이 받아들인 위험). 시한 5분은 DB 의 now() 로 잰다.
 */
@Component
class AppLoginCodes {

	/** 한 인증번호로 해 볼 수 있는 횟수(원문 §8). 맞힌 시도도 센다. */
	static final int MAX_ATTEMPTS = 5;

	private static final SecureRandom RANDOM = new SecureRandom();

	private final JdbcClient jdbc;

	AppLoginCodes(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	/** phone(정규화한 꼴)의 새 인증번호를 저장하고 보낼 원문을 돌려준다. 지난 번호는 여기서 치운다 — 따로 도는 작업을 두지 않는다. */
	String issue(String phone) {
		String code = String.format("%06d", RANDOM.nextInt(1_000_000));
		jdbc.sql("DELETE FROM app_login_codes WHERE expires_at <= now()").update();
		jdbc.sql("""
				INSERT INTO app_login_codes (phone, code_hash, expires_at, attempts) VALUES (?, ?, now() + interval '5 minutes', 0)
				ON CONFLICT (phone) DO UPDATE SET code_hash = EXCLUDED.code_hash, expires_at = EXCLUDED.expires_at, attempts = 0
				""").params(phone, hash(phone, code)).update();
		return code;
	}

	/**
	 * 한 번 해 본다. 틀린 횟수는 한 문장(UPDATE … RETURNING)으로 센다 — 읽고 나서 올리면 동시에 보낸 추측이 다섯 번을 넘는다. 맞으면 그 해시가 남아 있을 때만
	 * 지우고, 지운 요청만 참이다 — 같은 번호로 동시에 맞혀도 하나만 토큰을 받는다. 지남·다섯 번·요청 없음·틀림은 모두 거짓이다(이유를 나누지 않는다).
	 */
	boolean verify(String phone, String code) {
		Optional<byte[]> want = jdbc.sql("""
				UPDATE app_login_codes SET attempts = attempts + 1
				WHERE phone = ? AND expires_at > now() AND attempts < ? RETURNING code_hash
				""").params(phone, MAX_ATTEMPTS).query(byte[].class).optional();
		if (want.isEmpty() || !MessageDigest.isEqual(want.get(), hash(phone, code == null ? "" : code))) {
			return false;
		}
		return jdbc.sql("DELETE FROM app_login_codes WHERE phone = ? AND code_hash = ?").params(phone, want.get()).update() == 1;
	}

	static byte[] hash(String phone, String code) {
		return AppKeys.hash(phone + "\0" + code);
	}
}
