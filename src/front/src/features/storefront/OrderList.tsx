import { useQuery } from "@tanstack/react-query";
import { Link, useSearchParams } from "react-router";
import { api } from "@/shared/api/client";
import { LoadError, parsePage } from "@/shared/api/load";
import { orderStatusLabel } from "@/shared/lib/orderStatus";
import { useFocusOnMount } from "@/shared/lib/useFocusOnMount";
import { won } from "@/shared/lib/won";

/** 서버 OrdersController.MAX_PAGE */
const MAX_PAGE = 100;

/**
 * /orders — 내 주문(P-501, 3-F 5절). 회원 본인 주문만이다(비회원 조회로 연 주문은 없다 — 서버). 쪽은 주소의 ?page= 이고 손으로 고친 값은 1~100 으로 고쳐 읽는다.
 * 로그인 전(401)이면 「로그인」·「비회원 주문 조회」 링크. 값은 글자로만 그린다.
 */
export function OrderList() {
  const [params] = useSearchParams();
  const page = Math.min(parsePage(params.get("page")), MAX_PAGE);
  const heading = useFocusOnMount<HTMLHeadingElement>(page);
  const orders = useQuery({
    queryKey: ["shop", "orders", page],
    queryFn: async () => {
      const { data, response } = await api.GET("/api/shop/orders", { params: { query: { page: String(page) } } });
      if (response.status === 401) return null;
      if (!response.ok || !data) throw new LoadError(response.status);
      return data;
    },
  });
  const data = orders.data;
  const items = data?.items ?? [];
  return (
    <main className="mx-auto max-w-3xl p-6">
      <h1 ref={heading} tabIndex={-1} className="mb-4 text-2xl font-semibold outline-none">내 주문</h1>
      {/* 고정 문구만 — 서버 오류를 되비추지 않는다(NFR-210) */}
      {orders.isError && <p role="alert">주문을 불러오지 못했습니다</p>}
      {data === null && (
        <div className="space-y-2">
          <p>로그인하면 주문 내역을 볼 수 있습니다. 비회원 주문은 주문번호와 연락처로 찾습니다</p>
          <p className="flex gap-4">
            <Link to={`/login?next=${encodeURIComponent("/orders")}`} className="underline">로그인</Link>
            <Link to="/orders/guest" className="underline">비회원 주문 조회</Link>
          </p>
        </div>
      )}
      {data && (items.length === 0 ? <p>주문이 없습니다</p> : (
        <ul aria-label="주문 목록" className="divide-y">
          {items.map((o) => (
            <li key={o.order_no} className="flex flex-col gap-1 py-3">
              <Link to={`/orders/${encodeURIComponent(o.order_no ?? "")}`} className="break-all underline">{o.order_no}</Link>
              <span className="text-sm">{o.created_at && new Date(o.created_at).toLocaleDateString()} · {orderStatusLabel(o.status ?? "")}</span>
              <span className="[overflow-wrap:anywhere]">{(o.item_count ?? 0) > 1 ? `${o.first_item_name ?? ""} 외 ${(o.item_count ?? 0) - 1}건` : o.first_item_name}</span>
              <span>{won(o.total_amount ?? 0)}</span>
            </li>
          ))}
        </ul>
      ))}
      {data && (page > 1 || data.has_next) && (
        <nav aria-label="주문 목록 쪽" className="mt-4 flex gap-4">
          {page > 1 && <Link to={`?page=${page - 1}`} className="underline">이전</Link>}
          {data.has_next && <Link to={`?page=${page + 1}`} className="underline">다음</Link>}
        </nav>
      )}
    </main>
  );
}
