package dev.ondolithj.shared;

import static org.assertj.core.api.Assertions.assertThat;

import dev.ondolithj.config.ConfigFile;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import org.junit.jupiter.api.Test;

class SealTest {

	private static final String PLAIN = "smtp-pass-9f3a";

	private final Seal seal = new Seal(ConfigFile.newSealKey());

	@Test
	void 같은_값을_두_번_봉인하면_암호문이_다르고_둘_다_열린다() {
		String a = seal.seal("mail.password", PLAIN);
		String b = seal.seal("mail.password", PLAIN);
		assertThat(a).isNotEqualTo(b);
		assertThat(seal.open("mail.password", a)).contains(PLAIN);
		assertThat(seal.open("mail.password", b)).contains(PLAIN);
	}

	@Test
	void 키_이름이_다르면_열리지_않는다() {
		assertThat(seal.open("mail.other", seal.seal("mail.password", PLAIN))).isEmpty();
	}

	@Test
	void 다른_seal_key_로는_열리지_않는다() {
		String sealed = seal.seal("mail.password", PLAIN);
		assertThat(new Seal(ConfigFile.newSealKey()).open("mail.password", sealed)).isEmpty();
	}

	@Test
	void 깨진_값은_예외_없이_빈_값() {
		String sealed = seal.seal("mail.password", PLAIN);
		String tail = sealed.substring(3);
		byte[] raw = Base64.getDecoder().decode(tail);
		raw[raw.length - 1] ^= 1;
		for (String bad : new String[] { null, "", "v1:", "v2:" + tail, tail, "v1:%%%",
				"v1:" + Base64.getEncoder().encodeToString(new byte[27]),
				"v1:" + Base64.getEncoder().encodeToString(raw) }) {
			assertThat(seal.open("mail.password", bad)).as("값 %s", bad).isEmpty();
		}
	}

	@Test
	void 저장_꼴은_v1_뒤_IV_12_암호문_태그_16() {
		String sealed = seal.seal("mail.password", PLAIN);
		assertThat(sealed).startsWith("v1:").doesNotContain(PLAIN);
		byte[] raw = Base64.getDecoder().decode(sealed.substring(3));
		assertThat(raw).hasSize(12 + PLAIN.getBytes(StandardCharsets.UTF_8).length + 16);
	}
}
