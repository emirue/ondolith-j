package dev.ondolithj.site;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.security.access.prepost.PreAuthorize;

/**
 * /api/admin/site/ 아래 사이트 처리기에 반드시 단다(사이트 확장 스펙 2.3 — 약속). admin.access 와 그 사이트 키를 함께 요구한다(@AdminPermission 과 같은
 * 식 템플릿) — 사이트 키만 받은 역할은 관리자 경로에 들어오지 못한다. 키는 SiteExtension.permissions 에 적은 것만 된다. 없거나 등록되지 않은 키면 기동
 * 점검이 거부한다.
 */
@Target({ ElementType.METHOD, ElementType.TYPE })
@Retention(RetentionPolicy.RUNTIME)
@Documented
@PreAuthorize("hasAuthority('ADMIN_ACCESS') and hasAuthority('{value}')")
public @interface SiteAdmin {

	/** site.키 */
	String value();
}
