import { useQuery } from "@tanstack/react-query";
import { Link, useSearchParams } from "react-router";
import { api } from "@/shared/api/client";
import { LoadError, LoadFailure, parsePage } from "@/shared/api/load";
import { ORDER_STATUS, orderStatusLabel } from "@/shared/lib/orderStatus";
import { useFocusOnMount } from "@/shared/lib/useFocusOnMount";
import { won } from "@/shared/lib/won";
import { PeriodFilter } from "@/shared/ui/PeriodFilter";

/**
 * /admin/shop/orders — 주문 목록(A-504, 3-F 5절). 상태·기간·열린 환불·쪽은 주소의 ?status=&from=&to=&refund=open&page= 다(상세에서 뒤로
 * 오면 거르기가 남는다). 거르기를 바꾸면 1쪽이다. 빈 값은 주소·요청에 싣지 않는다. 합계 없이 다음 쪽이 있는지만 안다(서버 has_next).
 */
export function OrdersPage() {
  const [params, setParams] = useSearchParams();
  const status = params.get("status") ?? "";
  const from = params.get("from") ?? "";
  const to = params.get("to") ?? "";
  // 처리 중인 취소·환불(requested·sent)이 있는 주문만(3-G 최종 검토 I-1)
  const refund = params.get("refund") === "open" ? "open" : "";
  const page = parsePage(params.get("page"));
  const heading = useFocusOnMount<HTMLHeadingElement>(page);
  const orders = useQuery({
    queryKey: ["admin", "shop", "orders", status, from, to, refund, page],
    // 떠나면 지운다 — 로그아웃 뒤 같은 탭의 다른 계정에게 앞 사람의 행이 응답 전에 보이지 않게
    gcTime: 0,
    queryFn: async () => {
      const query = { status: status || undefined, from: from || undefined, to: to || undefined, refund: refund || undefined, page: String(page) };
      const { data, response } = await api.GET("/api/admin/shop/orders", { params: { query } });
      if (!response.ok || !data) throw new LoadError(response.status);
      return data;
    },
  });
  // 거르기를 바꾸면 쪽은 빠진다(1쪽)
  const filter = (f: { status?: string; from?: string; to?: string; refund?: string }) =>
    new URLSearchParams({ ...(f.status && { status: f.status }), ...(f.from && { from: f.from }), ...(f.to && { to: f.to }), ...(f.refund && { refund: f.refund }) });
  const link = (p: number) => `?${new URLSearchParams([...filter({ status, from, to, refund }), ["page", String(p)]])}`;
  const data = orders.data;
  const items = data?.items ?? [];
  return (
    <>
      <h2 ref={heading} tabIndex={-1} className="mb-4 text-xl font-semibold outline-none">주문</h2>
      <select
        aria-label="상태"
        className="mb-2 h-8 rounded-lg border border-input bg-transparent px-2.5 text-base md:text-sm"
        value={status}
        onChange={(e) => setParams(filter({ status: e.target.value, from, to, refund }))}
      >
        <option value="">전체</option>
        {Object.entries(ORDER_STATUS).map(([code, name]) => <option key={code} value={code}>{name}</option>)}
      </select>
      <label className="mb-2 ml-4 inline-flex items-center gap-2 text-sm">
        <input type="checkbox" checked={refund === "open"} onChange={(e) => setParams(filter({ status, from, to, refund: e.target.checked ? "open" : "" }))} />
        열린 환불만
      </label>
      <PeriodFilter from={from || undefined} to={to || undefined} onChange={(p) => setParams(filter({ status, ...p, refund }))} />
      {orders.isError && <LoadFailure error={orders.error} failed="주문 목록을 불러오지 못했습니다" />}
      {data && (
        <>
          {items.length === 0 ? <p>주문이 없습니다</p> : (
            // 좁은 화면에서는 표만 옆으로 민다 — 쪽 전체는 가로 스크롤이 없다
            <div tabIndex={0} role="region" aria-label="주문 목록 표" className="overflow-x-auto">
              <table aria-label="주문 목록" className="w-full text-left text-sm">
                <thead>
                  <tr>
                    {["주문번호", "주문 시각", "상태", "합계", "받는 사람", "회원", "품목"].map((h) => <th key={h} scope="col">{h}</th>)}
                  </tr>
                </thead>
                <tbody>
                  {items.map((o) => (
                    <tr key={o.order_no}>
                      <td><Link to={`/admin/shop/orders/${encodeURIComponent(o.order_no ?? "")}`} className="break-all underline">{o.order_no}</Link></td>
                      <td>{o.created_at && new Date(o.created_at).toLocaleString()}</td>
                      <td>{orderStatusLabel(o.status ?? "")}{o.open_refund && " · 환불 대기"}</td>
                      <td>{won(o.total_amount ?? 0)}</td>
                      <td className="[overflow-wrap:anywhere]">{o.receiver_name}</td>
                      <td>{o.member ? "회원" : "비회원"}</td>
                      <td className="[overflow-wrap:anywhere]">{(o.item_count ?? 0) > 1 ? `${o.first_item_name ?? ""} 외 ${(o.item_count ?? 0) - 1}건` : o.first_item_name}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          )}
          {(page > 1 || data.has_next) && (
            <nav aria-label="주문 목록 쪽" className="mt-4 flex gap-4">
              {page > 1 && <Link to={link(page - 1)} className="underline">이전</Link>}
              {data.has_next && <Link to={link(page + 1)} className="underline">다음</Link>}
            </nav>
          )}
        </>
      )}
    </>
  );
}
