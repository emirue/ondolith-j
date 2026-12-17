package fixture.turnstile;

import dev.ondolithj.shared.Turnstile;
import java.net.URI;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.context.annotation.Bean;

/**
 * 가짜 siteverify 주소(6-G). 시험 자원의 AutoConfiguration.imports 로만 들어가고 운영 컨텍스트에만 생긴다 — 모든 시험이 실제 Cloudflare 로 나가지 못한다.
 * 본 코드는 이 빈이 없으면 Turnstile 의 상수 주소를 쓴다. down 이면 닫힌 포트(1)다.
 */
@AutoConfiguration
@ConditionalOnBean(Turnstile.class)
public class FakeTurnstileConfig {

	@Bean
	Turnstile.Endpoint fakeTurnstileEndpoint() {
		return () -> URI.create((FakeTurnstile.down ? "http://127.0.0.1:1" : FakeTurnstile.base()) + "/siteverify");
	}
}
