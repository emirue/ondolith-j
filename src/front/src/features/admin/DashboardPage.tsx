import { useQuery } from "@tanstack/react-query";
import type { ReactElement } from "react";
import { Link } from "react-router";
import { useMe } from "@/features/auth/useMe";
import { useSite } from "@/features/home/useSite";
import { api } from "@/shared/api/client";
import { LoadError } from "@/shared/api/load";
import { missingRequired } from "@/shared/lib/business";
import { useFocusOnMount } from "@/shared/lib/useFocusOnMount";
// 타입만 — 값을 가져오면 AdminLayout 과 순환한다. 판정(adminSite)과 커머스 chunk 경계(ShopScreen)는 adminRoutes 가 넘긴다
import type { AdminSite } from "./AdminLayout";

/**
 * /admin — 대시보드(A-101, 3-J PJ-5~8). 위에서 아래로 사업자 경고·최근 글·최근 주문, 위젯이 없으면 안내 한 줄.
 * 최근 글은 서버의 읽기 술어가 거른다. 주문 위젯은 메뉴 「주문」과 같은 조건일 때만 그린다 — 거짓이면 주문 요청도 chunk 도 없다.
 * 모든 값은 글자로 그린다.
 */
export function DashboardPage({ site, orders }: { site: AdminSite; orders: ReactElement }) {
  const heading = useFocusOnMount<HTMLHeadingElement>();
  const can = useMe().data?.can;
  const business = useSite().data?.business;
  const posts = useQuery({
    queryKey: ["admin", "dashboard"],
    // 떠나면 지운다 — 로그아웃 뒤 같은 탭의 다른 계정에게 앞 사람의 글 제목이 응답 전에 보이지 않게
    gcTime: 0,
    queryFn: async () => {
      const { data, response } = await api.GET("/api/admin/dashboard");
      if (!response.ok || !data) throw new LoadError(response.status);
      return data;
    },
  });
  // A-201 과 같은 함수·글자(R-11). 서버 판정은 없다
  const missing = site.shop ? missingRequired(business) : [];
  const showOrders = can?.["order.view"] === true && site.orderView;
  const items = posts.data?.posts ?? [];
  return (
    <>
      <h2 ref={heading} tabIndex={-1} className="mb-4 text-xl font-semibold outline-none">대시보드</h2>
      {missing.length > 0 && (
        <p className="mb-4 text-sm font-medium">
          {`사업자 정보가 비어 있습니다: ${missing.join(", ")} — 전자상거래법 표시 의무 항목입니다`}
          {can?.["settings.update"] === true && <> <Link to="/admin/settings" className="underline">사이트 설정</Link></>}
        </p>
      )}
      {posts.isError && <p className="mb-4">최근 글을 불러오지 못했습니다</p>}
      {items.length > 0 && (
        <section className="mb-4">
          <h3 className="mb-2 font-semibold">최근 글</h3>
          <ul className="space-y-1 text-sm">
            {items.map((p) => (
              <li key={p.id} className="[overflow-wrap:anywhere]">
                <Link to={`/board/${p.board_slug}/${p.id}`} className="underline">{p.title}</Link>
                {` · ${p.author_name ?? "이름 없음"} · ${p.created_at ? new Date(p.created_at).toLocaleDateString() : ""}`}
              </li>
            ))}
          </ul>
        </section>
      )}
      {showOrders && orders}
      {posts.data && items.length === 0 && !showOrders && <p>위 메뉴에서 관리할 항목을 고르세요</p>}
    </>
  );
}
