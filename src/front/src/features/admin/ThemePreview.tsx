import { useEffect, useRef } from "react";
import { applyTheme, type SiteTheme } from "@/features/site/applyTheme";
import { SiteFooter } from "@/features/site/SiteFooter";
import { SiteHeader } from "@/features/site/SiteHeader";
import { SiteMenuView } from "@/features/site/SiteMenu";
import type { components } from "@/shared/api/schema";
import { Button } from "@/shared/ui/button";

type MenuNode = components["schemas"]["MenuNode"];

// 가짜 메뉴: 주소가 없어 모두 글자다(눌러도 갈 곳이 없다)
const MENU: MenuNode[] = [
  { title: "소개", url: null, children: [{ title: "연혁", url: null }] },
  { title: "소식", url: null },
  { title: "문의", url: null },
];

const str = (v: unknown) => (typeof v === "string" ? v : undefined);
const obj = (v: unknown) => (v !== null && typeof v === "object" ? (v as Record<string, unknown>) : null);

/**
 * 올리기 전 선언(서버 검증 전, 모양이 제멋대로일 수 있다) → 그릴 테마. 문자열만 남기고 색은 소문자로 맞춘다(서버가 저장할 때 하는 것과 같다).
 * 값이 표 밖이거나 hex 가 아니면 applyTheme 이 걸러 기본으로 그린다(1-D 스펙 8.3). 거부할지는 서버의 422 가 정한다.
 */
export function declarationTheme(d: Record<string, unknown>): SiteTheme {
  const colors = obj(d.colors);
  const layout = obj(d.layout);
  return {
    base: str(d.base),
    font: str(d.font),
    density: str(d.density),
    radius: str(d.radius),
    colors: colors && (Object.fromEntries(Object.entries(colors).flatMap(([k, v]) => (typeof v === "string" ? [[k, v.toLowerCase()]] : []))) as SiteTheme["colors"]),
    layout: layout ? { header: str(layout.header), menu: str(layout.menu) } : undefined,
  };
}

/**
 * 테마 미리보기 상자(1-D 스펙 7.3). 서버를 거치지 않고 선언을 이 상자에만 적용한다 — <html> 은 건드리지 않는다.
 * 공개 화면과 같은 표시 부품에 가짜 데이터를 넣어 그린다. 상자 안 링크는 눌러도 이동하지 않는다.
 */
export function ThemePreview({ theme }: { theme: SiteTheme }) {
  const box = useRef<HTMLDivElement>(null);
  useEffect(() => (box.current ? applyTheme(box.current, theme) : undefined), [theme]);
  return (
    <div
      ref={box}
      role="group"
      aria-label="테마 미리보기"
      className="rounded-md border bg-background text-foreground"
      onClickCapture={(e) => {
        if ((e.target as Element).closest("a")) e.preventDefault();
      }}
    >
      <SiteHeader name="미리보기" layout={theme.layout?.header} menu={<SiteMenuView items={MENU} layout={theme.layout?.menu} />} user={null} />
      <div className="space-y-3 p-4">
        <p className="text-xl font-semibold">제목입니다</p>
        <p>본문 한 단락입니다. 글꼴·간격·모서리·색이 이 상자에만 적용됩니다.</p>
        <Button type="button">단추</Button>
        <p className="text-sm text-muted-foreground">흐린 글줄입니다</p>
        <div className="rounded-md border p-3">테두리 상자</div>
      </div>
      <SiteFooter name="미리보기" layout={theme.layout?.header} />
    </div>
  );
}
