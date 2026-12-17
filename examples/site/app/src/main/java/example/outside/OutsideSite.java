package example.outside;

import dev.ondolithj.site.SiteExtension;
import dev.ondolithj.site.SiteLauncher;
import dev.ondolithj.site.SitePermission;
import java.util.List;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;

/** 사이트 모듈이자 main(사이트 확장 스펙 2.3). 패키지는 dev.ondolithj 밖이어야 한다. */
@Configuration
@ComponentScan
public class OutsideSite {

	public static void main(String[] args) {
		SiteLauncher.main(args, OutsideSite.class);
	}

	/** 사이트 권한(사이트 확장 스펙 PR2). 기동 때 권한 표에 들어가고 역할 편집기가 이름과 함께 준다. */
	@Bean
	SiteExtension extension() {
		return new SiteExtension(List.of(new SitePermission("site.hello", "인사말 보기")));
	}
}
