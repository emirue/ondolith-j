package fixture.site;

import dev.ondolithj.auth.PublicApi;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** @AppApi 대신 @PublicApi 를 단 사이트 처리기. 스캔 범위 밖이라 UnmarkedSite 로만 들어간다. */
@RestController
public class Unmarked {

	@PublicApi
	@GetMapping("/api/app/v1/open")
	public String open() {
		return "open";
	}
}
