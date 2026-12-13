import { useQuery } from "@tanstack/react-query";
import { useState } from "react";
import { api } from "@/shared/api/client";
import { LoadError, LoadFailure } from "@/shared/api/load";
import { useFocusOnMount } from "@/shared/lib/useFocusOnMount";
import { Button } from "@/shared/ui/button";
import { PeriodFilter } from "@/shared/ui/PeriodFilter";

const UNHANDLED: Record<string, string> = {
  received: "처리되지 않았습니다 — 결제 목록에서 PG 결과로 반영하세요",
  failed: "다시 시도해도 처리하지 못했습니다 — 결제 목록에서 PG 결과로 반영하세요",
};

/**
 * /admin/shop/webhooks — 웹훅 이력(A-603, 3-E 6절). 서버가 received 를 먼저, 수신 시각 내림차순으로 100행씩 준다. 재처리 단추는 없다.
 * 원문 앞부분은 글자로만 그린다(태그가 그려지지 않는다). 잘린 원문은 「앞 4,096자」 표지. 기간(FR-712)을 바꾸면 0쪽, 빈 기간은 요청에 싣지 않는다.
 */
export function WebhooksPage() {
  const [page, setPage] = useState(0);
  const [period, setPeriod] = useState<{ from?: string; to?: string }>({});
  const heading = useFocusOnMount<HTMLHeadingElement>(page);
  const webhooks = useQuery({
    queryKey: ["admin", "shop", "webhooks", period.from, period.to, page],
    // 떠나면 지운다 — 로그아웃 뒤 같은 탭의 다른 계정에게 앞 사람의 행이 응답 전에 보이지 않게
    gcTime: 0,
    queryFn: async () => {
      const { data, response } = await api.GET("/api/admin/shop/webhooks", { params: { query: { page: String(page), ...period } } });
      if (!response.ok || !data) throw new LoadError(response.status);
      return data;
    },
  });
  const data = webhooks.data;
  return (
    <>
      <h2 ref={heading} tabIndex={-1} className="mb-4 text-xl font-semibold outline-none">웹훅 이력</h2>
      <PeriodFilter
        {...period}
        onChange={(p) => {
          setPeriod(p);
          setPage(0);
        }}
      />
      {webhooks.isError && <LoadFailure error={webhooks.error} failed="웹훅 이력을 불러오지 못했습니다" />}
      {data && (
        <>
          {(data.items ?? []).length === 0 ? <p>받은 웹훅이 없습니다</p> : (
            <ul aria-label="웹훅 목록" className="divide-y">
              {(data.items ?? []).map((w) => (
                <li key={w.id} className={`space-y-1 py-2 ${UNHANDLED[w.status ?? ""] ? "border-l-4 border-destructive pl-2" : ""}`}>
                  <p className="flex flex-wrap gap-x-3 text-sm">
                    <span>{w.created_at && new Date(w.created_at).toLocaleString()}</span>
                    <span>{w.pg} · {w.event_type}</span>
                    <span className="break-all">{w.order_no}</span>
                    <span>{w.status}{w.outcome && ` · ${w.outcome}`}</span>
                  </p>
                  {UNHANDLED[w.status ?? ""] && <p className="text-sm font-semibold text-destructive">{UNHANDLED[w.status ?? ""]}</p>}
                  {/* 4,096자 한 줄도 320px 에서 넘치지 않게 줄바꿈한다 */}
                  <pre className="whitespace-pre-wrap break-all text-xs">{w.payload_head}</pre>
                  {w.payload_cut && <p className="text-xs text-muted-foreground">앞 4,096자</p>}
                </li>
              ))}
            </ul>
          )}
          <nav aria-label="웹훅 이력 쪽" className="mt-4 flex gap-2">
            {page > 0 && <Button type="button" variant="outline" onClick={() => setPage(page - 1)}>이전 쪽</Button>}
            {data.has_next && <Button type="button" variant="outline" onClick={() => setPage(page + 1)}>다음 쪽</Button>}
          </nav>
        </>
      )}
    </>
  );
}
