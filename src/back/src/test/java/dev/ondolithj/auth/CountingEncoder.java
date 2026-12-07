package dev.ondolithj.auth;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

/**
 * 세는 인코더(1-E 스펙 6.10·13.2). 실제 BCrypt 에 위임하고 두 가지를 센다: encode 호출, BCrypt 모양({@code $2…}) 해시가
 * 넘어온 matches 호출. 빈 해시는 라이브러리가 대조 없이 false 를 내므로 matches 호출 수만 세면 갈리지 않는다(I-1).
 */
public final class CountingEncoder implements PasswordEncoder {

	private final BCryptPasswordEncoder bcrypt = new BCryptPasswordEncoder();

	private final AtomicInteger encodes = new AtomicInteger();

	private final AtomicInteger bcryptMatches = new AtomicInteger();

	private final List<String> encodedRaw = new CopyOnWriteArrayList<>();

	@Override
	public String encode(CharSequence raw) {
		encodes.incrementAndGet();
		encodedRaw.add(raw.toString());
		return bcrypt.encode(raw);
	}

	@Override
	public boolean matches(CharSequence raw, String encoded) {
		if (encoded != null && encoded.startsWith("$2")) {
			bcryptMatches.incrementAndGet();
		}
		return bcrypt.matches(raw, encoded);
	}

	@Override
	public boolean upgradeEncoding(String encoded) {
		return bcrypt.upgradeEncoding(encoded);
	}

	public int encodes() {
		return encodes.get();
	}

	public int bcryptMatches() {
		return bcryptMatches.get();
	}

	/** encode 에 넘어온 원문(시험 메모리에만). */
	public List<String> encodedRaw() {
		return List.copyOf(encodedRaw);
	}

	public void reset() {
		encodes.set(0);
		bcryptMatches.set(0);
		encodedRaw.clear();
	}
}
