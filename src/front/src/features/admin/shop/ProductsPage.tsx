import { useQuery } from "@tanstack/react-query";
import { Link, useSearchParams } from "react-router";
import { useMe } from "@/features/auth/useMe";
import { api } from "@/shared/api/client";
import { LoadError, LoadFailure, parsePage } from "@/shared/api/load";
import { useFocusOnMount } from "@/shared/lib/useFocusOnMount";
import { Button } from "@/shared/ui/button";
import { Input } from "@/shared/ui/input";
import { Label } from "@/shared/ui/label";
import { won } from "./ProductEditPage";

/** 쪽 링크. 검색어·공개 거르기를 잃지 않는다. */
const pageLink = (page: number, q: string, visible: string) => `?${new URLSearchParams({ ...(q && { q }), ...(visible && { visible }), page: String(page) })}`;

/**
 * /admin/shop/products — 상품 목록(A-501). 쪽·검색어·공개 거르기는 주소의 ?q=&visible=&page= (뒤로 가기가 된다).
 * 이름은 늘 편집 링크다 — 목록과 편집 화면이 같은 product.view 다(FR-706). 재고는 판매 중 조합만 센다(서버).
 */
export function ProductsPage() {
  const [params, setParams] = useSearchParams();
  const page = parsePage(params.get("page"));
  const q = params.get("q") ?? "";
  // 서버는 참·거짓만 받는다 — 손으로 고친 값은 거르지 않는 것으로 본다
  const raw = params.get("visible");
  const visible = raw === "true" || raw === "false" ? raw : "";
  const heading = useFocusOnMount<HTMLHeadingElement>(page, q, visible);
  const can = useMe().data?.can;
  const products = useQuery({
    queryKey: ["admin", "shop", "products", { page, q, visible }],
    // 떠나면 지운다 — 로그아웃 뒤 같은 탭의 다른 계정에게 앞 사람의 행이 응답 전에 보이지 않게
    gcTime: 0,
    queryFn: async () => {
      const query = { page, q: q || undefined, visible: visible === "" ? undefined : visible === "true" };
      const { data, response } = await api.GET("/api/admin/shop/products", { params: { query } });
      if (!response.ok || !data) throw new LoadError(response.status);
      return data;
    },
  });
  const data = products.data;
  return (
    <>
      <h2 ref={heading} tabIndex={-1} className="mb-4 text-xl font-semibold outline-none">상품</h2>
      {can?.["product.manage"] === true && <Link to="/admin/shop/products/new" className="underline">새 상품</Link>}
      {/* 검색은 주소만 바꾼다 — 보내는 요청이 없어 잠그지 않는다. 주소가 바뀌면 key 로 칸을 다시 채운다 */}
      <form
        key={`${q}|${visible}`}
        role="search"
        className="my-4 flex flex-wrap items-end gap-2"
        onSubmit={(e) => {
          e.preventDefault();
          const form = new FormData(e.currentTarget);
          const next = { q: String(form.get("q") ?? ""), visible: String(form.get("visible") ?? "") };
          setParams(Object.fromEntries(Object.entries(next).filter(([, v]) => v)));
        }}
      >
        <div className="space-y-1">
          <Label htmlFor="q">검색</Label>
          <Input id="q" name="q" type="search" defaultValue={q} />
        </div>
        <div className="space-y-1">
          <Label htmlFor="visible">공개</Label>
          <select id="visible" name="visible" defaultValue={visible} className="h-8 rounded-lg border border-input bg-transparent px-2.5 text-base md:text-sm">
            <option value="">전체</option>
            <option value="true">공개</option>
            <option value="false">숨김</option>
          </select>
        </div>
        <Button type="submit" variant="outline">검색</Button>
      </form>
      {products.isError && <LoadFailure error={products.error} failed="상품 목록을 불러오지 못했습니다" />}
      {data && (
        <>
          {/* 좁은 화면에서는 표만 옆으로 민다 — 쪽 전체는 가로 스크롤이 없다(스펙 5.5) */}
          <div tabIndex={0} role="region" aria-label="상품 목록 표" className="overflow-x-auto">
            <table aria-label="상품 목록" className="w-full text-left text-sm">
              <thead>
                <tr>
                  {["사진", "이름", "주소", "기본가", "공개", "판매 중 조합", "재고"].map((h) => <th key={h} scope="col">{h}</th>)}
                </tr>
              </thead>
              <tbody>
                {(data.items ?? []).map((p) => (
                  <tr key={p.id}>
                    {/* 이름이 옆 링크에 있다 — 사진은 꾸밈이다 */}
                    <td>{p.image_id && <img src={`/api/admin/shop/images/${p.image_id}/thumb`} alt="" className="h-12 w-12 object-cover" />}</td>
                    <td className="[overflow-wrap:anywhere]"><Link to={`/admin/shop/products/${p.id}`} className="underline">{p.name}</Link></td>
                    <td className="break-all">{p.slug}</td>
                    <td>{won(p.base_price ?? 0)}</td>
                    <td>{p.is_visible ? "공개" : "숨김"}</td>
                    <td>{p.variant_count}</td>
                    <td>{!p.variant_count ? "판매할 조합 없음" : p.stock_total === 0 ? "품절" : p.stock_total}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
          <nav aria-label="상품 목록 쪽" className="mt-4 flex gap-4">
            {page > 1 && (data.items?.length ? (
              <Link to={pageLink(page - 1, q, visible)} className="underline">이전</Link>
            ) : (
              // M-9: 범위 밖 쪽(주소를 손으로 고침)에서 「이전」을 누르며 거슬러 오르지 않게
              <Link to={pageLink(1, q, visible)} className="underline">첫 쪽으로</Link>
            ))}
            {data.has_next && <Link to={pageLink(page + 1, q, visible)} className="underline">다음</Link>}
          </nav>
        </>
      )}
    </>
  );
}
