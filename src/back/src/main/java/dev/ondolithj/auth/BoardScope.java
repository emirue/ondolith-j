package dev.ondolithj.auth;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 게시판 범위 권한을 쓰는 처리기의 표시(Phase 2 스펙 1.5). 보안 표시(@PublicApi·@SignedIn·@RequiresPermission(ADMIN_ACCESS)) 위에
 * 붙고, 스스로는 막지 않는다(@PreAuthorize 없음) — 게시판마다의 판정은 질의의 술어(BoardAccess.canOn)가 한다. 값은 그 처리기의
 * 질의가 canOn 으로 묻는 키 전부다. 기동 점검이 값이 모두 범위 가능인지 보고, 쓰는 권한으로 센다.
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface BoardScope {

	Permission[] value();
}
