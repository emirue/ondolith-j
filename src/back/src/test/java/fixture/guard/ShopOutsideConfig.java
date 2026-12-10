package fixture.guard;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

/** 허용 빈을 함께 들인다 — 없으면 「dev.ondolithj 밖의 처리기」가 먼저 멈춰 checkCommerce 를 빼도 시험이 Red 가 되지 않는다. */
@Configuration
@Import(AllowOutsideConfig.class)
public class ShopOutsideConfig {

	@Bean
	ShopOutside shopOutside() {
		return new ShopOutside();
	}
}
