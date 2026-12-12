import { useQuery } from "@tanstack/react-query";
import { Link, useParams, useSearchParams } from "react-router";
import { api } from "@/shared/api/client";
import { LoadError, parsePage } from "@/shared/api/load";
import { useFocusOnMount } from "@/shared/lib/useFocusOnMount";
import { won } from "@/shared/lib/won";
import { NotFound } from "@/shared/ui/NotFound";

const SORTS = [["new", "신상품순"], ["price", "낮은 가격순"], ["price_desc", "높은 가격순"], ["name", "이름순"]] as const;
/** 서버 StorefrontController.MAX_PAGE */
const MAX_PAGE = 100;

/**
 * /shop·/shop/c/:slug — 공개 상품 목록·카테고리·검색(3-B 5.2). 정렬·쪽·검색어는 주소의 ?sort=&page=&q= 다(뒤로 가기가 된다).
 * 손으로 고친 주소는 오류 화면이 아니라 고쳐 읽는다 — 쪽은 1~100(해석 14-2), 정렬은 허용 넷 밖이면 신상품순.
 * 이름은 글자로만 그린다. 404(없는 카테고리)는 찾을 수 없음이다.
 */
export function ProductList() {
  const { slug } = useParams();
  const [params, setParams] = useSearchParams();
  const q = params.get("q") ?? "";
  const sort = SORTS.find(([key]) => key === params.get("sort"))?.[0] ?? "new";
  const page = Math.min(parsePage(params.get("page")), MAX_PAGE);
  const products = useQuery({
    queryKey: ["shop", "products", { category: slug ?? null, q, sort, page }],
    queryFn: async () => {
      const query = { category: slug, q: q || undefined, sort: sort === "new" ? undefined : sort, page: String(page) };
      const { data, error, response } = await api.GET("/api/shop/products", { params: { query } });
      if (response.status === 404) return null;
      // 낱말이 없는 검색어(공백·연산자만)는 서버 errors.q 를 보인다
      if (response.status === 422) return { invalid: error?.errors?.q ?? "" };
      if (!response.ok || !data) throw new LoadError(response.status);
      return data;
    },
  });
  const data = products.data;
  const list = data && !("invalid" in data) ? data : undefined;
  const title = q ? `‘${q}’ 검색 결과` : slug ? list?.category?.name : "상품";
  // 정렬은 넣지 않는다 — 고르는 동안 초점이 h1 로 빠지지 않게(BoardList 와 같다)
  const heading = useFocusOnMount<HTMLHeadingElement>(title, page);
  if (data === null) return <NotFound />;
  const link = (p: number) => `?${new URLSearchParams({ ...(sort !== "new" && { sort }), ...(q && { q }), page: String(p) })}`;
  const items = list?.items ?? [];
  return (
    <main className="mx-auto max-w-3xl p-6">
      <h1 ref={heading} tabIndex={-1} className="mb-4 text-2xl font-semibold outline-none [overflow-wrap:anywhere]">{title}</h1>
      <select
        aria-label="정렬"
        className="mb-4 h-8 rounded-lg border border-input bg-transparent px-2.5 text-base md:text-sm"
        value={sort}
        onChange={(e) => setParams({ sort: e.target.value, ...(q && { q }) })}
      >
        {SORTS.map(([key, label]) => <option key={key} value={key}>{label}</option>)}
      </select>
      {/* 고정 문구만 — 서버 오류를 되비추지 않는다(NFR-210) */}
      {products.isError && <p role="alert">상품을 불러오지 못했습니다</p>}
      {data && "invalid" in data && <p role="alert">{data.invalid}</p>}
      {list && (items.length === 0 ? <p>상품이 없습니다</p> : (
        <ul aria-label="상품 목록" className="grid gap-4 sm:grid-cols-2 md:grid-cols-3">
          {items.map((p) => (
            <li key={p.id} className="min-w-0">
              {/* 이름이 바로 아래 링크다 — 사진은 꾸밈. 크기는 CSS 비율 상자 */}
              {p.image_id && <img src={`/api/shop/images/${p.image_id}/thumb`} alt="" loading="lazy" className="mb-1 aspect-square w-full rounded-md object-cover" />}
              <Link to={`/shop/p/${p.slug}`} className="block underline [overflow-wrap:anywhere]">{p.name}</Link>
              <span className="block">{p.price == null ? "판매 준비 중" : `${won(p.price)}${p.price_varies ? "~" : ""}`}</span>
              {p.price != null && p.sold_out && <span className="block font-semibold">품절</span>}
            </li>
          ))}
        </ul>
      ))}
      {list && (page > 1 || list.has_next) && (
        <nav aria-label="상품 목록 쪽" className="mt-4 flex gap-4">
          {page > 1 && <Link to={link(page - 1)} className="underline">이전</Link>}
          {list.has_next && <Link to={link(page + 1)} className="underline">다음</Link>}
        </nav>
      )}
    </main>
  );
}
