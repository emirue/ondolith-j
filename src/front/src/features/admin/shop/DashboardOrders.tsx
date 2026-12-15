import { useQuery } from "@tanstack/react-query";
import { Link } from "react-router";
import { api } from "@/shared/api/client";
import { LoadError } from "@/shared/api/load";
import { orderStatusLabel } from "@/shared/lib/orderStatus";
import { won } from "@/shared/lib/won";

/**
 * 대시보드의 최근 주문(A-101, 3-J PJ-6). 주문 목록(A-504)과 같은 GET 의 첫 쪽에서 앞 다섯 줄. 커머스 chunk 안이라 cms 관리자·편집자는 받지 않는다.
 * 수령인 이름은 그리지 않는다.
 */
export function DashboardOrders() {
  const orders = useQuery({
    queryKey: ["admin", "shop", "orders", "dashboard"],
    // 떠나면 지운다 — 로그아웃 뒤 같은 탭의 다른 계정에게 앞 사람의 행이 응답 전에 보이지 않게
    gcTime: 0,
    queryFn: async () => {
      const { data, response } = await api.GET("/api/admin/shop/orders");
      if (!response.ok || !data) throw new LoadError(response.status);
      return data;
    },
  });
  const items = (orders.data?.items ?? []).slice(0, 5);
  return (
    <section className="mb-4">
      <h3 className="mb-2 font-semibold">최근 주문</h3>
      {orders.isError && <p>최근 주문을 불러오지 못했습니다</p>}
      {orders.data && (items.length === 0 ? <p className="text-sm">주문이 없습니다</p> : (
        <ul className="space-y-1 text-sm">
          {items.map((o) => (
            <li key={o.order_no}>
              <Link to={`/admin/shop/orders/${encodeURIComponent(o.order_no ?? "")}`} className="break-all underline">{o.order_no}</Link>
              {` · ${orderStatusLabel(o.status ?? "")} · ${won(o.total_amount ?? 0)} · ${o.created_at ? new Date(o.created_at).toLocaleDateString() : ""}`}
            </li>
          ))}
        </ul>
      ))}
    </section>
  );
}
