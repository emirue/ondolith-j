import { useState, type ReactNode } from "react";
import { Link } from "react-router";

// 머리글·바닥글 모양 표(1-D 스펙 6.5). 같은 DOM 에 클래스만 바꾼다. 표 밖 값은 bar
export const HEADERS = {
  bar: { header: "flex flex-wrap items-center justify-between gap-4 p-4", footer: "p-4" },
  centered: { header: "flex flex-col items-center gap-4 p-4 text-center", footer: "p-4 text-center" },
} as const;

export const headerOf = (v: string | undefined) => HEADERS[v !== undefined && Object.hasOwn(HEADERS, v) ? (v as keyof typeof HEADERS) : "bar"];

/**
 * 공개 화면 머리글(표시만). 메뉴·검색·사용자 칸은 노드로 받는다. 로고(A-201, 6-I)가 있으면 홈 링크가 사이트 이름을 alt 로 한 그림이다. 그림을 못 읽으면
 * (사진 행은 있고 파일이 없는 등) 이름 글자로 되돌리고, 다른 주소가 오면 다시 그린다. 높이 속성만 둔다 — 비율을 모르니 너비는 자동이고 높이는 h-8 과 같은 32px 다.
 */
export function SiteHeader({ name, logo, layout, menu, search, user }: { name?: string; logo?: string | null; layout?: string; menu: ReactNode; search?: ReactNode; user: ReactNode }) {
  const [broken, setBroken] = useState<string | null>(null);
  return (
    <header className={`site-header ${headerOf(layout).header}`}>
      {name && <Link to="/">{logo && logo !== broken ? <img src={logo} alt={name} height={32} className="h-8 w-auto" onError={() => setBroken(logo)} /> : name}</Link>}
      {menu}
      {search}
      {user}
    </header>
  );
}
