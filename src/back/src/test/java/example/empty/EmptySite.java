package example.empty;

import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;

/** 처리기가 없는 사이트 모듈 — siteext 의 관리 경로(A-213)만 더해지고 사이트 API 목록은 빈다. example.site 스캔 밖에 둔다. */
@Configuration
@ComponentScan
public class EmptySite {
}
