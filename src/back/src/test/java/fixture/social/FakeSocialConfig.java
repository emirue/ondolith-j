package fixture.social;

import dev.ondolithj.auth.SocialClient;
import dev.ondolithj.auth.SocialProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.context.annotation.Bean;

/**
 * 가짜 인가 서버 주소(소셜 로그인 스펙). 시험 자원의 AutoConfiguration.imports 로만 들어가고 운영 컨텍스트에만 생긴다 — 모든 시험이 실제 프로바이더로
 * 나가지 못한다. 본 코드는 이 빈이 없으면 SocialProvider 의 상수 주소를 쓴다.
 */
@AutoConfiguration
@ConditionalOnBean(SocialClient.class)
public class FakeSocialConfig {

	@Bean
	SocialProvider.Addresses fakeSocialAddresses() {
		return p -> {
			String base = FakeSocial.base() + "/" + p.key();
			return new SocialProvider.Endpoints(base + "/authorize", base + "/token", base + "/userinfo");
		};
	}
}
