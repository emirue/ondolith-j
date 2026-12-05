import { useQuery } from "@tanstack/react-query";
import { Link } from "react-router";
import { api } from "@/shared/api/client";
import type { components } from "@/shared/api/schema";
import { linkHref } from "@/shared/lib/linkHref";

type MenuNode = components["schemas"]["MenuNode"];

// 메뉴 모양 표(1-D 스펙 6.5). top 은 최상위 ul, nested 는 하위 ul(M-8). 표 밖 값은 inline. stacked 는 가운데 정렬 머리글 아래에서도 들여쓰기가 보이게 왼쪽 정렬(검토 I-1)
const MENUS = {
  inline: { top: "flex flex-wrap gap-4", nested: "ml-4 list-none" },
  stacked: { top: "flex flex-col gap-1 text-left", nested: "ml-4 flex flex-col gap-1" },
} as const;

/** 머리글의 사이트 메뉴(1-C4 스펙 7.2). 못 읽거나 비면 아무것도 그리지 않는다 — 본문은 그대로 보인다. 제목은 텍스트 노드로만 그린다. */
export function SiteMenu({ layout }: { layout?: string }) {
  const menus = useQuery({
    queryKey: ["menus"],
    queryFn: async () => {
      const { data, response } = await api.GET("/api/menus");
      if (!response.ok || !data) throw new Error(`menus ${response.status}`);
      return data;
    },
  });
  return <SiteMenuView items={menus.data?.items ?? []} layout={layout} />;
}

/** 메뉴 표시 부품. 관리 화면의 테마 미리보기(1-D 스펙 7.3)도 가짜 노드로 같은 모양을 그린다. */
export function SiteMenuView({ items, layout }: { items: MenuNode[]; layout?: string }) {
  if (items.length === 0) return null;
  const m = MENUS[layout !== undefined && Object.hasOwn(MENUS, layout) ? (layout as keyof typeof MENUS) : "inline"];
  return <nav aria-label="사이트 메뉴" className="break-all"><Items items={items} top={m.top} nested={m.nested} depth={0} /></nav>;
}

function Items({ items, top, nested, depth }: { items: MenuNode[]; top: string; nested: string; depth: number }) {
  return (
    <ul className={depth === 0 ? top : nested}>
      {items.map((m, i) => (
        <li key={i}>
          <Entry node={m} />
          {m.children && m.children.length > 0 && <Items items={m.children} top={top} nested={nested} depth={depth + 1} />}
        </li>
      ))}
    </ul>
  );
}

// 저장된 값이 규칙을 벗어났을 수 있다(DB 직접 수정) — 그릴 때 linkHref 로 다시 판정하고 못 통과하면 글자
function Entry({ node }: { node: MenuNode }) {
  const title = node.title ?? "";
  const t = node.url == null ? null : linkHref(node.url);
  if (t === null) return <span>{title}</span>;
  if (t.startsWith("/")) return <Link to={t}>{title}</Link>;
  return <a href={t}>{title}</a>;
}
