package dev.ondolithj.auth;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.authentication.session.ChangeSessionIdAuthenticationStrategy;
import org.springframework.security.web.authentication.session.CompositeSessionAuthenticationStrategy;
import org.springframework.security.web.authentication.session.SessionAuthenticationStrategy;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfAuthenticationStrategy;
import tools.jackson.databind.json.JsonMapper;

/** 운영 컨텍스트의 로그인 부품(1-A 스펙 3절). 설치 컨텍스트는 이 패키지를 스캔하지 않는다 — 로그인·세션이 없다. */
@Configuration
@EnableConfigurationProperties(RateLimitProperties.class)
class AuthConfig {

	/**
	 * 주입 아홉 곳(Login·Me·Reauth·Verify·Withdraw·Search·Posts·StorefrontController, adminRateLimitFilter)은 이름 없이 받는다 — 둘째 빈이
	 * 생겨도 이쪽이 기본이다. 키 상한이 없다 — 분당 창이라 키 수가 처리량 × 60초로 묶인다(4-B 스펙 PB-7).
	 */
	@Bean
	@Primary
	RateLimiter rateLimiter() {
		return new RateLimiter(Clock.systemUTC());
	}

	/** 시간당 한도 버킷(시험 메일 등). 받는 쪽은 {@code @Qualifier("hourlyLimiter")}. */
	@Bean
	RateLimiter hourlyLimiter() {
		return new RateLimiter(Clock.systemUTC(), Duration.ofHours(1), 10_000);
	}

	/**
	 * 회원 사진 올리기 한도(Phase 2 스펙 1.10, 2-E1 계획 해석 4). hourlyLimiter 와 키 상한을 함께 세지 않는다 — 함께 세면 한 시간에 많은 계정이
	 * 올릴 때 가입·재설정이 막힌다(S-10 과 같은 까닭). 받는 쪽은 {@code @Qualifier("uploadLimiter")}. A-310 은 세지 않는다.
	 */
	@Bean
	RateLimiter uploadLimiter() {
		return new RateLimiter(Clock.systemUTC(), Duration.ofHours(1), 10_000);
	}

	/**
	 * 올리기의 IP 키({@code upload-ip:}) 전용. uploadLimiter 에 두면 IP 를 바꿔 가며 만든 키가 상한 1만을 채워 처음 올리는 계정을 막는다
	 * (4-B 최종 검토 I-3). 메모리는 1만 키로 묶고, 가득 차면 창이 끝날 때까지 새 IP 는 세지 않고 통과시킨다 — 계정 한도는 이미 지난 요청이다.
	 */
	@Bean
	RateLimiter uploadIpLimiter() {
		return new RateLimiter(Clock.systemUTC(), Duration.ofHours(1), 10_000, true);
	}

	@Bean
	Reauth reauth() {
		return new Reauth(Clock.systemUTC());
	}

	@Bean
	AdminRateLimitFilter adminRateLimitFilter(RateLimiter limiter, RateLimitProperties limits, JsonMapper json) {
		return new AdminRateLimitFilter(limiter, limits, json);
	}

	/** 보안 체인에만 넣는다(SecurityConfig). 서블릿 필터로도 등록되면 같은 요청을 두 번 센다. */
	@Bean
	FilterRegistrationBean<AdminRateLimitFilter> adminRateLimitFilterRegistration(AdminRateLimitFilter filter) {
		FilterRegistrationBean<AdminRateLimitFilter> r = new FilterRegistrationBean<>(filter);
		r.setEnabled(false);
		return r;
	}

	@Bean
	SecurityContextRepository sessionContextRepository(ActorQuery actors) {
		return new SessionContextRepository(actors);
	}

	/** 로그인 대조와 처리기(P-109 등)가 함께 쓰는 인코더 하나(1-E 스펙 6.10). */
	@Bean
	PasswordEncoder passwordEncoder() {
		return new BCryptPasswordEncoder();
	}

	/**
	 * 비활성 계정은 「없는 계정」으로 조회한다 — DaoAuthenticationProvider 는 비활성 검사를 비밀번호 대조 전에 해서,
	 * 그대로 두면 비활성 계정만 BCrypt 를 건너뛰어 응답 시간으로 존재가 드러난다. 없는 계정은 Spring 이 가짜 BCrypt 비교를 한다.
	 * 빈 해시 계정은 기동 때 한 번 만든 난수 해시로 대조하고 자격증명 만료로 거절한다(1-E 스펙 6.10, {@link LoginUser#of}).
	 */
	@Bean
	AuthenticationManager loginAuthentication(JdbcClient jdbc, PasswordEncoder encoder) {
		String standIn = standIn(encoder);
		UserDetailsService users = email -> jdbc
			.sql("SELECT id, email, password_hash, sessions_valid_from, email_verified_at IS NOT NULL AS verified "
					+ "FROM users WHERE email = ? AND is_active")
			.param(email)
			.query((rs, n) -> LoginUser.of(rs.getObject("id", UUID.class), rs.getString("email"),
					rs.getString("password_hash"), rs.getObject("sessions_valid_from", OffsetDateTime.class).toInstant(),
					rs.getBoolean("verified"), standIn))
			.optional()
			.orElseThrow(() -> new UsernameNotFoundException("없는 계정"));
		return manager(users, encoder);
	}

	static AuthenticationManager manager(UserDetailsService users, PasswordEncoder encoder) {
		DaoAuthenticationProvider provider = new DaoAuthenticationProvider(users);
		provider.setPasswordEncoder(encoder);
		return new ProviderManager(provider);
	}

	/**
	 * 빈 해시 대신 넘길 BCrypt 해시. 원문은 32바이트 난수이고 이 함수 밖으로 나가지 않는다 — 고정 해시(저장소에 박힌 값·Spring 의
	 * userNotFoundPassword)면 그 원문을 아는 사람이 빈 해시 계정 전부의 대조를 맞힌다.
	 */
	static String standIn(PasswordEncoder encoder) {
		byte[] raw = new byte[32];
		new SecureRandom().nextBytes(raw);
		return encoder.encode(Base64.getEncoder().encodeToString(raw));
	}

	/** 로그인 때 세션 ID 를 새로 받고(FR-204) CSRF 토큰을 바꾼다. REST 로그인에서는 Spring 이 이것을 자동으로 걸지 않는다. */
	@Bean
	SessionAuthenticationStrategy loginSessionStrategy() {
		return new CompositeSessionAuthenticationStrategy(List.of(new ChangeSessionIdAuthenticationStrategy(),
				new CsrfAuthenticationStrategy(CookieCsrfTokenRepository.withHttpOnlyFalse())));
	}
}
