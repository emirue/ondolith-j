import { useQuery } from "@tanstack/react-query";
import { Link } from "react-router";
import { api } from "@/shared/api/client";
import type { components } from "@/shared/api/schema";
import { linkHref } from "@/shared/lib/linkHref";

type MenuNode = components["schemas"]["MenuNode"];

/** 머리글의 사이트 메뉴(1-C4 스펙 7.2). 못 읽거나 비면 아무것도 그리지 않는다 — 본문은 그대로 보인다. 제목은 텍스트 노드로만 그린다. */
export function SiteMenu() {
  const menus = useQuery({
    queryKey: ["menus"],
    queryFn: async () => {
      const { data, response } = await api.GET("/api/menus");
      if (!response.ok || !data) throw new Error(`menus ${response.status}`);
      return data;
    },
  });
  const items = menus.data?.items ?? [];
  if (items.length === 0) return null;
  return <nav aria-label="사이트 메뉴" className="break-all"><Items items={items} /></nav>;
}

function Items({ items }: { items: MenuNode[] }) {
  return (
    <ul>
      {items.map((m, i) => (
        <li key={i}>
          <Entry node={m} />
          {m.children && m.children.length > 0 && <Items items={m.children} />}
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
