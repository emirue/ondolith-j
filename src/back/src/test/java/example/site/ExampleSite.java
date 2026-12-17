package example.site;

import dev.ondolithj.site.SiteExtension;
import dev.ondolithj.site.SitePermission;
import java.util.List;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;

/** 시험용 사이트 모듈(사이트 확장 스펙 4절 PR1~3 고정물). dev.ondolithj 밖이다. 표는 src/test/resources/db/site 가 만든다. 문자 로그인은 ExamplePhones 다. */
@Configuration
@ComponentScan
public class ExampleSite {

	@Bean
	SiteExtension extension(ExamplePhones phones) {
		return new SiteExtension(List.of(new SitePermission("site.notes_view", "메모 보기"),
				new SitePermission("site.notes_edit", "메모 쓰기")), phones::subject, phones::send);
	}
}
