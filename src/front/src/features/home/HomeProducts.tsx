import { Link } from "react-router";
import { won } from "@/shared/lib/won";

// 생성된 응답 형(schema.d.ts)이 칸을 모두 선택으로 둔다 — ProductList 와 같이 그대로 받는다
export type HomeProduct = { id?: string; slug?: string; name?: string; price?: number | null; price_varies?: boolean; sold_out?: boolean; image_id?: string | null };

/** 홈의 신상품 구역(홈 스펙 4절). 상품 목록(ProductList)과 같은 카드 모양이고, 쇼핑몰 묶음이 아니라 홈 안에서 따로 받는다. */
export default function HomeProducts({ items }: { items: HomeProduct[] }) {
  return (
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
  );
}
