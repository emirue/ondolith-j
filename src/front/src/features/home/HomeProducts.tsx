import { useQuery } from "@tanstack/react-query";
import { useEffect } from "react";
import { Link } from "react-router";
import { api } from "@/shared/api/client";
import { won } from "@/shared/lib/won";

/**
 * 홈의 신상품 구역(홈 스펙 3·4절). 공개 상품 목록(/api/shop/products)의 앞 6개를 상품 목록(ProductList)과 같은 카드로 그린다.
 * 쇼핑몰 주소·문구가 cms 방문자의 묶음에 들지 않게(3-B B-15) 조회까지 이 부품 안에 두고 홈 화면이 lazy 로 받는다.
 * 개수를 위로 알린다 — 비어 있으면 구역을 그리지 않고, 홈의 「비어 있습니다」 안내 판단에 쓴다. 목록 실패는 0 개다.
 */
export default function HomeProducts({ onCount }: { onCount: (n: number) => void }) {
  const list = useQuery({
    queryKey: ["shop", "products", "home"],
    queryFn: async () => {
      const { data, response } = await api.GET("/api/shop/products");
      if (!response.ok || !data) throw new Error(`products ${response.status}`);
      return data;
    },
  });
  const items = (list.data?.items ?? []).slice(0, 6);
  const settled = !list.isPending;
  useEffect(() => {
    if (settled) onCount(items.length);
  }, [settled, items.length, onCount]);
  if (items.length === 0) return null;
  return (
    <section className="mt-8">
      <h2 className="mb-2 text-xl font-semibold">신상품</h2>
      <ul aria-label="신상품 목록" className="grid gap-4 sm:grid-cols-2 md:grid-cols-3">
        {items.map((p) => (
          <li key={p.id} className="min-w-0">
            {p.image_id && <img src={`/api/shop/images/${p.image_id}/thumb`} alt="" loading="lazy" className="mb-1 aspect-square w-full rounded-md object-cover" />}
            <Link to={`/shop/p/${p.slug}`} className="block underline [overflow-wrap:anywhere]">{p.name}</Link>
            <span className="block">{p.price == null ? "판매 준비 중" : `${won(p.price)}${p.price_varies ? "~" : ""}`}</span>
            {p.price != null && p.sold_out && <span className="block font-semibold">품절</span>}
          </li>
        ))}
      </ul>
    </section>
  );
}
