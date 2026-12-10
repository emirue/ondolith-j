package fixture.guard;

import dev.ondolithj.auth.PublicApi;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** commerce 패키지 밖의 커머스 경로 처리기 — cms 에도 열린다. 기동 점검이 막아야 한다(3-A1 스펙 2.2 ④). 표시는 하나라 다른 규칙이 걸리지 않는다. */
@RestController
public class ShopOutside {

	@PublicApi
	@GetMapping("/api/shop/probe")
	public Map<String, Object> probe() {
		return Map.of();
	}
}
