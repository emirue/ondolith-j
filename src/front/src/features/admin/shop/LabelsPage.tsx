import { useQuery } from "@tanstack/react-query";
import { useParams } from "react-router";
import { api } from "@/shared/api/client";
import { LoadError, LoadFailure } from "@/shared/api/load";
import { useFocusOnMount } from "@/shared/lib/useFocusOnMount";
import { Button } from "@/shared/ui/button";

/**
 * /admin/shop/products/:id/labels — QR 라벨(A-513). 서버가 조합마다 QR 좌표(size·path)를 싣고 화면이 <svg> 로 감싼다(3-I PI-3).
 * path 는 속성 값이라 React 가 이스케이프한다 — HTML 로 넣지 않는다. 인쇄 때는 단추와 셸(AdminLayout)이 숨는다.
 */
export function LabelsPage() {
  const { id = "" } = useParams();
  const heading = useFocusOnMount<HTMLHeadingElement>();
  const sheet = useQuery({
    queryKey: ["admin", "shop", "labels", id],
    // 떠나면 지운다 — 로그아웃 뒤 같은 탭의 다른 계정에게 앞 사람의 값이 응답 전에 보이지 않게
    gcTime: 0,
    queryFn: async () => {
      const { data, response } = await api.GET("/api/admin/shop/products/{id}/labels", { params: { path: { id } } });
      if (!response.ok || !data) throw new LoadError(response.status);
      return data;
    },
  });
  const data = sheet.data;
  return (
    <>
      <h2 ref={heading} tabIndex={-1} className="mb-4 text-xl font-semibold outline-none print:hidden">QR 라벨</h2>
      {sheet.isError && <LoadFailure error={sheet.error} failed="라벨을 불러오지 못했습니다" />}
      {data && (
        <>
          <Button type="button" className="mb-4 print:hidden" onClick={() => window.print()}>인쇄</Button>
          <ul aria-label="라벨" className="grid grid-cols-[repeat(auto-fill,minmax(10rem,1fr))] gap-4">
            {(data.labels ?? []).map((l) => (
              <li key={l.variant_id} className="break-inside-avoid text-sm [overflow-wrap:anywhere]">
                <svg viewBox={`0 0 ${l.size} ${l.size}`} shapeRendering="crispEdges" role="img" aria-label={`${data.product_name} ${l.option_label} QR`} className="w-full">
                  <path d={l.path} />
                </svg>
                <p>{data.product_name}</p>
                <p>{l.option_label}</p>
                <p>{l.sku}</p>
              </li>
            ))}
          </ul>
        </>
      )}
    </>
  );
}
