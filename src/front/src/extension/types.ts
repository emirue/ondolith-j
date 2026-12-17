import type { ReactElement } from "react";

/**
 * 사이트 관리 화면 하나(사이트 확장 스펙 2.7). ADMIN_SCREENS 와 같은 칸이다 — path 는 /admin/site/ 뒤(라우터 변수 가능 — 그러면 menu: false), name 은
 * 30자 이하, perm 은 SiteExtension.permissions 에 적은 site.… 키. menu: false 는 메뉴에 없고 주소로만 여는 화면이다.
 */
export type SiteScreen = { path: string; name: string; perm: `site.${string}`; menu: boolean; element: ReactElement };

/** 사이트 빌드가 @site 로 내보내는 값. 관리자 메뉴의 「사이트」 묶음과 /admin/site/ 아래 라우트가 된다. */
export type SiteExtension = { screens: SiteScreen[] };
