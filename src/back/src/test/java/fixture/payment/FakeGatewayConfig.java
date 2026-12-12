package fixture.payment;

import dev.ondolithj.commerce.CommerceModule;
import dev.ondolithj.commerce.payment.PaymentGateway;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.context.annotation.Bean;

/**
 * 가짜 PG 공장(3-D 스펙 PD-26). 시험 자원의 AutoConfiguration.imports 로만 들어가고 shop 컨텍스트에만 생긴다. 본 코드는 이 빈이 없으면 토스
 * 공장(상수 주소)을 쓴다.
 */
@AutoConfiguration
@ConditionalOnBean(CommerceModule.class)
public class FakeGatewayConfig {

	@Bean
	PaymentGateway.Factory fakePaymentGateway() {
		return secret -> {
			FakeGateway.SECRETS.add(secret);
			return new FakeGateway();
		};
	}
}
