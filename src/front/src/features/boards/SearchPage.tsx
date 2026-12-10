import { Link, useSearchParams } from "react-router";
import { SiteSearch } from "@/features/site/SiteSearch";
import { useFocusOnMount } from "@/shared/lib/useFocusOnMount";
import { Pagination } from "./Pagination";
import { useSearch, validId, validSlug } from "./queries";

/**
 * /search — 통합 검색(P-212, 2-F 해석 17). 무엇이 보이는지는 서버가 정한다(읽을 수 있는 글만, 최신순).
 * 게시판 이름·제목·요약은 글자로만 그린다. 제목 링크는 서버 꼴의 슬러그·id 일 때만이다.
 */
export function SearchPage() {
  const [params] = useSearchParams();
  const q = params.get("q") ?? "";
  const page = params.get("page");
  const search = useSearch(q, page);
  // 다시 찾거나 쪽을 넘기면 h1 로(M-3)
  const heading = useFocusOnMount<HTMLHeadingElement>(q, page);
  const data = search.data;
  return (
    <main className="mx-auto max-w-2xl p-6">
      <h1 ref={heading} tabIndex={-1} className="mb-4 text-2xl font-semibold outline-none">검색</h1>
      <div className="mb-4">
        {/* 주소의 q 가 바뀌면(머리글에서 다시 찾음) 처음 값도 바뀌게 새로 그린다 */}
        <SiteSearch key={q} label="다시 검색" q={q} />
      </div>
      {q.trim() === "" ? (
        <p>검색어를 입력하세요</p>
      ) : search.isError ? (
        // 고정 문구만 — 서버 오류를 되비추지 않는다(NFR-210)
        <p role="alert">검색하지 못했습니다</p>
      ) : data && "invalid" in data ? (
        <p role="alert">{data.invalid}</p>
      ) : data && (
        <>
          <p className="mb-4 text-sm">{data.capped ? "전체 10,000건 이상" : `전체 ${data.total}건`}</p>
          {(data.items ?? []).length === 0 ? <p>검색 결과가 없습니다</p> : (
            <ul aria-label="검색 결과" className="divide-y">
              {(data.items ?? []).map((r) => (
                <li key={r.id} className="flex flex-wrap gap-x-3 gap-y-1 py-2">
                  <span className="w-full min-w-0 text-sm [overflow-wrap:anywhere]">{r.board_name}</span>
                  {validSlug(r.board_slug ?? "") && validId(r.id ?? "")
                    ? <Link to={`/board/${r.board_slug}/${r.id}`} className="min-w-0 underline [overflow-wrap:anywhere]">{r.title}</Link>
                    : <span className="min-w-0 [overflow-wrap:anywhere]">{r.title}</span>}
                  <span className="text-sm">{r.created_at && new Date(r.created_at).toLocaleDateString()}</span>
                  <p className="w-full min-w-0 text-sm [overflow-wrap:anywhere]">{r.snippet}</p>
                </li>
              ))}
            </ul>
          )}
          <Pagination page={data.page ?? 1} lastPage={data.last_page ?? 1} link={(p) => `?${new URLSearchParams({ q, page: String(p) })}`} />
        </>
      )}
    </main>
  );
}
