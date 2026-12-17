package fixture.site;

import dev.ondolithj.auth.GuardCheck;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** @AppApi 없는 사이트 처리기(Unmarked)를 더한다. 사이트 패키지는 Launcher 대신 여기서 등록한다(GuardCheckTest 의 설치 컨텍스트). */
@Configuration
public class UnmarkedSite {

	@Bean
	GuardCheck.SitePackage sitePackage() {
		return new GuardCheck.SitePackage("fixture.site");
	}

	@Bean
	Unmarked unmarked() {
		return new Unmarked();
	}
}
