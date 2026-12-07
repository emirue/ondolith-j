package dev.ondolithj.auth;

import static dev.ondolithj.auth.AuthFixture.PASSWORD;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.CredentialsExpiredException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;

/** 빈 해시 계정(1-E 스펙 6.10, T3): 기동 난수 BCrypt 로 한 번 대조하고(층 1) 자격증명 만료로 거절한다(층 2). */
class EmptyHashTest {

	static final String EMPTY = "empty@ondolith.test";

	static final String SET = "set@ondolith.test";

	/** 시험만 아는 원문으로 만든 대신 해시. */
	static final String STAND_IN_RAW = "stand-in-원문-시험";

	private final CountingEncoder enc = new CountingEncoder();

	private final String standIn = enc.encode(STAND_IN_RAW);

	private final String setHash = enc.encode(PASSWORD);

	private final UserDetailsService users = email -> switch (email) {
		case EMPTY -> LoginUser.of(UUID.randomUUID(), EMPTY, "", Instant.now(), true, standIn);
		case SET -> LoginUser.of(UUID.randomUUID(), SET, setHash, Instant.now(), true, standIn);
		default -> throw new UsernameNotFoundException("없는 계정");
	};

	private final AuthenticationManager m = AuthConfig.manager(users, enc);

	private void login(String email, String password) {
		m.authenticate(UsernamePasswordAuthenticationToken.unauthenticated(email, password));
	}

	@Test
	void 빈_해시_없는_계정_틀린_비밀번호는_각각_BCrypt_모양_해시로_한_번_대조한다() {
		for (String email : List.of(EMPTY, "nobody@ondolith.test", SET)) {
			enc.reset();
			assertThatThrownBy(() -> login(email, "wrong-pass-0000")).isInstanceOf(AuthenticationException.class);
			assertThat(enc.bcryptMatches()).as(email).isEqualTo(1);
		}
	}

	@Test
	void 빈_해시_계정은_기동_더미의_원문을_맞혀도_자격증명_만료로_실패한다() {
		assertThatThrownBy(() -> login(EMPTY, STAND_IN_RAW)).isInstanceOf(CredentialsExpiredException.class);
	}

	@Test
	void 기동_더미는_부를_때마다_다른_32바이트_난수로_만든다() {
		enc.reset();
		String first = AuthConfig.standIn(enc);
		String second = AuthConfig.standIn(enc);
		List<String> raws = enc.encodedRaw();
		assertThat(raws).hasSize(2).doesNotHaveDuplicates().doesNotContain("userNotFoundPassword", "");
		for (String raw : raws) {
			assertThat(Base64.getDecoder().decode(raw)).hasSize(32);
		}
		assertThat(first).startsWith("$2");
		assertThat(second).startsWith("$2");
	}
}
