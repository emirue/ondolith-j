package dev.ondolithj.commerce;

import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;

/**
 * 커머스 등록 단위(3-A1 스펙 A1-1). 커머스 코드는 모두 이 패키지 아래에 둔다. RunningApplication 의 스캔은 이 패키지를 빼고,
 * 사이트 유형이 shop 일 때만 Launcher 가 이 클래스를 소스로 더한다. 클래스마다 조건 표시를 붙이지 않는다 — 패키지가 표시다.
 */
@Configuration
@ComponentScan("dev.ondolithj.commerce")
public class CommerceModule {
}
