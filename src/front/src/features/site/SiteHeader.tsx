import type { ReactNode } from "react";
import { Link } from "react-router";

// 머리글·바닥글 모양 표(1-D 스펙 6.5). 같은 DOM 에 클래스만 바꾼다. 표 밖 값은 bar
export const HEADERS = {
  bar: { header: "flex flex-wrap items-center justify-between gap-4 p-4", footer: "p-4" },
  centered: { header: "flex flex-col items-center gap-4 p-4 text-center", footer: "p-4 text-center" },
} as const;

export const headerOf = (v: string | undefined) => HEADERS[v !== undefined && Object.hasOwn(HEADERS, v) ? (v as keyof typeof HEADERS) : "bar"];

/** 공개 화면 머리글(표시만). 메뉴·검색·사용자 칸은 노드로 받는다. 로고(A-201, 6-I)가 있으면 홈 링크가 사이트 이름을 alt 로 한 그림이다. */
export function SiteHeader({ name, logo, layout, menu, search, user }: { name?: string; logo?: string | null; layout?: string; menu: ReactNode; search?: ReactNode; user: ReactNode }) {
  return (
    <header className={`site-header ${headerOf(layout).header}`}>
      {name && <Link to="/">{logo ? <img src={logo} alt={name} className="h-8 w-auto" /> : name}</Link>}
      {menu}
      {search}
      {user}
    </header>
  );
}
