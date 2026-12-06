package dev.ondolithj.shared;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.Optional;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** DB 에 두는 비밀(SMTP 비밀번호)의 봉인(1-E 스펙 3.3). AES-256-GCM, AAD = 키 이름, 봉인마다 새 IV. */
@Component
public final class Seal {

	private static final String PREFIX = "v1:";
	private static final int IV = 12;
	private static final int TAG = 16;

	private final SecureRandom random = new SecureRandom();
	private final SecretKeySpec key;

	public Seal(@Value("${ondolithj.seal-key}") String base64Key) {
		byte[] k = Base64.getDecoder().decode(base64Key);
		if (k.length != 32) {
			throw new IllegalArgumentException("seal.key 는 32바이트여야 합니다");
		}
		this.key = new SecretKeySpec(k, "AES");
	}

	public String seal(String name, String plain) {
		try {
			byte[] iv = new byte[IV];
			random.nextBytes(iv);
			byte[] out = cipher(Cipher.ENCRYPT_MODE, name, iv).doFinal(plain.getBytes(StandardCharsets.UTF_8));
			return PREFIX + Base64.getEncoder().encodeToString(ByteBuffer.allocate(IV + out.length).put(iv).put(out).array());
		}
		catch (GeneralSecurityException e) {
			throw new IllegalStateException(e);
		}
	}

	/** 열리지 않는 모든 경우(접두사·base64·길이·태그)는 빈 값이다. 예외·값을 로그에 남기지 않는다. */
	public Optional<String> open(String name, String sealed) {
		if (sealed == null || !sealed.startsWith(PREFIX)) {
			return Optional.empty();
		}
		try {
			byte[] raw = Base64.getDecoder().decode(sealed.substring(PREFIX.length()));
			if (raw.length < IV + TAG) {
				return Optional.empty();
			}
			byte[] plain = cipher(Cipher.DECRYPT_MODE, name, Arrays.copyOf(raw, IV))
				.doFinal(raw, IV, raw.length - IV);
			return Optional.of(new String(plain, StandardCharsets.UTF_8));
		}
		catch (GeneralSecurityException | IllegalArgumentException e) {
			return Optional.empty();
		}
	}

	private Cipher cipher(int mode, String name, byte[] iv) throws GeneralSecurityException {
		Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
		c.init(mode, key, new GCMParameterSpec(TAG * 8, iv));
		c.updateAAD(name.getBytes(StandardCharsets.UTF_8));
		return c;
	}
}
