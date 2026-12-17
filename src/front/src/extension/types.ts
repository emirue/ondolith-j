import type { ReactElement } from "react";

/** 사이트 관리 화면 하나(사이트 확장 스펙 2.7). ADMIN_SCREENS 와 같은 칸이다 — path 는 /admin/site/ 뒤, name 은 30자 이하, perm 은 site.… */
export type SiteScreen = { path: string; name: string; perm: `site.${string}`; menu: boolean; element: ReactElement };

/** 사이트 빌드가 @site 로 내보내는 값. 사이트 묶음 메뉴는 PR2 에서 그린다 — PR1 은 있고 없음(A-213 메뉴)만 본다. */
export type SiteExtension = { screens: SiteScreen[] };
