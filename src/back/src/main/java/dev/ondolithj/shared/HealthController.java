package dev.ondolithj.shared;

import dev.ondolithj.auth.PublicApi;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 두 컨텍스트에 모두 있는 유일한 API. 프런트가 이것으로 화면을 고른다. 판은 싣지 않는다 — jar 판과 가져온 프런트 껍데기의 판은 A-602 가
 * 보인다(4-D 스펙 PD-13, U8 (나) — 사용자 확인 전).
 */
@RestController
public class HealthController {

	public record Health(String state) {
	}

	private final Health health;

	public HealthController(AppState state) {
		this.health = new Health(state.state());
	}

	@PublicApi
	@GetMapping("/api/health")
	public Health health() {
		return health;
	}
}
