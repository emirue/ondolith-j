import { useQuery } from "@tanstack/react-query";
import { useParams } from "react-router";
import { api } from "@/shared/api/client";
import { LoadError } from "@/shared/api/load";
import { useFocusOnMount } from "@/shared/lib/useFocusOnMount";
import { NotFound } from "@/shared/ui/NotFound";

/** /shop/terms/:id — 약관 보기(P-411, 3-C 6.4). 주문서의 「본문 보기」가 새 창으로 연다. 시행 전·없음·UUID 아님은 같은 404 다. 본문은 글자로만 그린다. */
export function TermsView() {
  const { id = "" } = useParams();
  const terms = useQuery({
    queryKey: ["shop", "terms", id],
    queryFn: async () => {
      const { data, response } = await api.GET("/api/shop/terms/{id}", { params: { path: { id } } });
      if (response.status === 404) return null;
      if (!response.ok || !data) throw new LoadError(response.status);
      return data;
    },
  });
  const heading = useFocusOnMount<HTMLHeadingElement>(terms.data);
  if (terms.data === null) return <NotFound />;
  // 고정 문구만 — 서버 오류를 되비추지 않는다(NFR-210)
  if (terms.isError) return <main className="mx-auto max-w-3xl p-6"><p role="alert">약관을 불러오지 못했습니다</p></main>;
  const t = terms.data;
  if (!t) return null;
  return (
    <main className="mx-auto max-w-3xl space-y-4 p-6">
      <h1 ref={heading} tabIndex={-1} className="text-2xl font-semibold outline-none [overflow-wrap:anywhere]">{`${t.kind} (${t.version})`}</h1>
      <p className="text-sm">{`시행일 ${new Date(t.effective_at ?? "").toLocaleDateString()}`}</p>
      <p className="whitespace-pre-line [overflow-wrap:anywhere]">{t.body}</p>
    </main>
  );
}
