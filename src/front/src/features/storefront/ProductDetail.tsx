import { useQuery, useQueryClient } from "@tanstack/react-query";
import { useId, useRef, useState } from "react";
import { Link, useParams } from "react-router";
import { api } from "@/shared/api/client";
import { LoadError } from "@/shared/api/load";
import type { components } from "@/shared/api/schema";
import { SaveAlert, useSave } from "@/shared/api/useSave";
import { useFocusOnMount } from "@/shared/lib/useFocusOnMount";
import { won } from "@/shared/lib/won";
import { Button } from "@/shared/ui/button";
import { Input } from "@/shared/ui/input";
import { Label } from "@/shared/ui/label";
import { NotFound } from "@/shared/ui/NotFound";

type Product = components["schemas"]["ProductView"];
/** 서버 CartController.MAX_QUANTITY */
const MAX_QUANTITY = 999;

/**
 * /shop/p/:slug — 공개 상품 상세(3-B 5.3). 404(없음·숨김)는 찾을 수 없음이다.
 * 이름·설명·옵션 값은 글자로만 그린다(설명은 평문 — 3-A2 R-18). 사진은 첫 장만 바로 받고 나머지는 lazy 다.
 */
export function ProductDetail() {
  const { slug = "" } = useParams();
  const product = useQuery({
    queryKey: ["shop", "product", slug],
    queryFn: async () => {
      const { data, response } = await api.GET("/api/shop/products/{slug}", { params: { path: { slug } } });
      if (response.status === 404) return null;
      if (!response.ok || !data) throw new LoadError(response.status);
      return data;
    },
  });
  const heading = useFocusOnMount<HTMLHeadingElement>(product.data);
  if (product.data === null) return <NotFound />;
  // 고정 문구만 — 서버 오류를 되비추지 않는다(NFR-210)
  if (product.isError) return <main className="mx-auto max-w-3xl p-6"><p role="alert">상품을 불러오지 못했습니다</p></main>;
  const p = product.data;
  if (!p) return null;
  return (
    <main className="mx-auto max-w-3xl space-y-4 p-6">
      <h1 ref={heading} tabIndex={-1} className="text-2xl font-semibold outline-none [overflow-wrap:anywhere]">{p.name}</h1>
      {(p.images ?? []).map((img, i) => (
        <img
          key={img.id}
          src={`/api/shop/images/${img.id}`}
          width={img.width}
          height={img.height}
          alt={i === 0 ? p.name : `${p.name} 사진 ${i + 1}`}
          loading={i === 0 ? undefined : "lazy"}
          className="h-auto max-w-full rounded-md"
        />
      ))}
      <p className="whitespace-pre-line [overflow-wrap:anywhere]">{p.description}</p>
      {/* 상품마다 새로 마운트한다 — 고른 옵션·수량이 다른 상품에 남지 않게 */}
      <Buy key={p.id} product={p} />
    </main>
  );
}

/**
 * 옵션 고르기와 담기. 그룹을 모두 고르면 option_values 가 모두 맞는 판매 중 조합을 찾는다. 담기 본문은 {variant_id, quantity} 뿐이다(스펙 6절 2.5).
 * 품절·판매하지 않는 조합이면 단추를 끈다(해석 14-3) — 막는 것은 서버다(422·404).
 */
function Buy({ product }: { product: Product }) {
  const id = useId();
  const queries = useQueryClient();
  const qty = useRef<HTMLInputElement>(null);
  const [picked, setPicked] = useState<Record<string, string>>({});
  const [quantity, setQuantity] = useState("1");
  const save = useSave<{ variant_id: string; quantity: number }>({
    send: (body) => api.POST("/api/shop/cart/items", { body }),
    success: "장바구니에 담았습니다",
    onSuccess: () => queries.invalidateQueries({ queryKey: ["shop", "cart"] }),
    focus: () => qty.current?.focus(),
  });
  const groups = product.options ?? [];
  const variants = product.variants ?? [];
  if (variants.length === 0) return <p>판매 준비 중입니다</p>;
  const chosen = groups.every((g) => picked[g.name ?? ""]);
  const variant = chosen ? variants.find((v) => Object.entries(v.option_values ?? {}).every(([k, value]) => picked[k] === value)) : undefined;
  const stock = variant?.stock ?? 0;
  // 422 의 detail 은 고정 문구다 — 칸 문구는 errors 에 있다(계획 「자리 가정 정정」)
  const error = save.fieldErrors.quantity ?? save.fieldErrors.variant_id;
  return (
    <form
      noValidate
      className="space-y-4"
      onSubmit={(e) => {
        e.preventDefault();
        if (variant && stock > 0) save.save({ variant_id: variant.id ?? "", quantity: Number(quantity) });
      }}
    >
      {groups.map((g, i) => (
        <div key={g.name} className="space-y-1">
          <Label htmlFor={`${id}-${i}`}>{g.name}</Label>
          <select
            id={`${id}-${i}`}
            value={picked[g.name ?? ""] ?? ""}
            onChange={(e) => {
              save.reset();
              setPicked({ ...picked, [g.name ?? ""]: e.target.value });
            }}
            className="h-8 w-full rounded-lg border border-input bg-transparent px-2.5 text-base md:text-sm"
          >
            <option value="">선택하세요</option>
            {(g.values ?? []).map((v) => <option key={v} value={v}>{v}</option>)}
          </select>
        </div>
      ))}
      {chosen && !variant && <p>판매하지 않는 조합입니다</p>}
      {variant && (
        <p>
          <span className="block text-lg font-semibold">{won(variant.price ?? 0)}</span>
          <span className="block">{stock > 0 ? `재고 ${stock}개` : "품절"}</span>
        </p>
      )}
      {variant && stock > 0 && (
        <div className="space-y-1">
          <Label htmlFor={`${id}-quantity`}>수량</Label>
          {/* 정수 검사는 칸의 min·max 로 돕는다 — 막는 것은 서버다(422 문구가 칸 아래) */}
          <Input
            ref={qty}
            id={`${id}-quantity`}
            type="number"
            min={1}
            max={Math.min(stock, MAX_QUANTITY)}
            value={quantity}
            onChange={(e) => setQuantity(e.target.value)}
            aria-invalid={error ? true : undefined}
            aria-describedby={error ? `${id}-error` : undefined}
            className="w-24"
          />
          {error && <p id={`${id}-error`} className="text-sm text-destructive">{error}</p>}
        </div>
      )}
      <SaveAlert failure={save.failure} />
      <div className="flex flex-wrap items-center gap-4">
        <Button type="submit" disabled={!variant || stock === 0} aria-disabled={save.pending || undefined}>
          {save.pending ? "처리 중…" : "장바구니에 담기"}
        </Button>
        {save.done && <Link to="/cart" className="underline">장바구니 보기</Link>}
      </div>
    </form>
  );
}
