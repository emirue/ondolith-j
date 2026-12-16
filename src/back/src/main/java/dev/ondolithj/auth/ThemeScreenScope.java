package dev.ondolithj.auth;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 테마 화면 범위 권한(theme.edit_content, 6-J1)을 쓰는 처리기의 표시. @BoardScope 와 같은 자리다 — 보안 표시(@RequiresPermission(ADMIN_ACCESS))
 * 위에 붙고 스스로는 막지 않는다. 화면마다의 판정(최고 관리자 ∨ 전역 부여 ∨ 그 화면 부여)은 처리기 본문이 한다. 기동 점검이 쓰는 권한으로 센다.
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface ThemeScreenScope {
}
