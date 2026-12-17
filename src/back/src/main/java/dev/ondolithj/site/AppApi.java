package dev.ondolithj.site;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.security.access.prepost.PreAuthorize;

/**
 * /api/app/ 아래 사이트 처리기에 반드시 단다(사이트 확장 스펙 2.3 — 약속). 없으면 기동 점검이 거부한다 — 빈 값이 열린 쪽이 되지 않게.
 * 앱 체인이 잘못 걸려도 메서드에서 한 번 더 막히도록 권한 식을 품는다(3.1).
 */
@Target({ ElementType.METHOD, ElementType.TYPE })
@Retention(RetentionPolicy.RUNTIME)
@Documented
@PreAuthorize("hasAuthority('{value}')")
public @interface AppApi {

	Auth value();
}
