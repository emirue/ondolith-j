package example.outside;

import dev.ondolithj.site.SiteLauncher;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;

/** 사이트 모듈이자 main(사이트 확장 스펙 2.3). 패키지는 dev.ondolithj 밖이어야 한다. */
@Configuration
@ComponentScan
public class OutsideSite {

	public static void main(String[] args) {
		SiteLauncher.main(args, OutsideSite.class);
	}
}
