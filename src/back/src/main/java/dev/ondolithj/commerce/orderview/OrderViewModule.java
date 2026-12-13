package dev.ondolithj.commerce.orderview;

import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;

/**
 * 「cms + 주문 있음」의 등록 단위(3-F 스펙 PF-22). 사이트가 cms 인데 주문이 있으면 Launcher 가 CommerceModule 대신 이 클래스를 소스로 더한다 —
 * 주문 목록·상세(A-504·A-505)의 GET 만 남는다(정산·분쟁 대응). shop 에서는 CommerceModule 의 스캔이 이 패키지를 이미 덮는다.
 */
@Configuration
@ComponentScan("dev.ondolithj.commerce.orderview")
public class OrderViewModule {
}
