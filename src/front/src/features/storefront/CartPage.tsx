import { useQueryClient } from "@tanstack/react-query";
import { useId, useRef, useState } from "react";
import { Link } from "react-router";
import { api } from "@/shared/api/client";
import type { components } from "@/shared/api/schema";
import { SaveAlert, useSave } from "@/shared/api/useSave";
import { useFocusOnMount } from "@/shared/lib/useFocusOnMount";
import { won } from "@/shared/lib/won";
import { Button } from "@/shared/ui/button";
import { ConfirmButton } from "@/shared/ui/confirm";
import { Input } from "@/shared/ui/input";
import { useCart } from "./ShopBar";

type Line = components["schemas"]["CartLine"];
/** 서버 CartController.MAX_QUANTITY */
const MAX_QUANTITY = 999;
/** 서버 수량 문구와 같은 글자(해석 14-4) */
const QUANTITY_ERROR = "1~999 사이의 정수로 입력하세요";
// 확인 단추는 이름에 상품 이름을 싣는다(5.5) — 긴 이름이 320px 에서 쪽을 밀지 않게 단추 글자를 줄바꿈한다
const WRAP = "[&>button]:h-auto [&>button]:min-h-8 [&>button]:whitespace-normal [&>button]:[overflow-wrap:anywhere]";

/**
 * /cart — 내 장바구니(3-B 5.4). 단가·합계는 늘 서버가 지금 값으로 셈한다. 배송비는 주문서(3-C)가 보인다.
 * 「주문하기」는 줄이 있고 모두 ok 이고 20억을 넘지 않을 때만이다(3-C 6.2) — 아니면 이미 보이는 문구가 까닭을 말한다.
 * 변경·빼기·비우기가 성공하면, 변경이 422 면 장바구니를 다시 읽는다(그사이 숨겨진 상품은 「판매하지 않는 상품」 줄이 된다 — Review Focus 4).
 */
export function CartPage() {
  const heading = useFocusOnMount<HTMLHeadingElement>();
  const queries = useQueryClient();
  const cart = useCart();
  const data = cart.data;
  const items = data?.items ?? [];
  const reread = () => queries.invalidateQueries({ queryKey: ["shop", "cart"] });
  const clear = useSave({ send: () => api.POST("/api/shop/cart/clear"), success: "장바구니를 비웠습니다", onSuccess: reread });
  return (
    <main className="mx-auto max-w-3xl p-6">
      <h1 ref={heading} tabIndex={-1} className="mb-4 text-2xl font-semibold outline-none">장바구니</h1>
      {/* 고정 문구만 — 서버 오류를 되비추지 않는다(NFR-210) */}
      {cart.isError && <p role="alert">장바구니를 불러오지 못했습니다</p>}
      {data && (items.length === 0 ? (
        <>
          <p>장바구니가 비었습니다</p>
          <Link to="/shop" className="underline">상품 보러 가기</Link>
        </>
      ) : (
        <>
          <ul aria-label="장바구니" className="divide-y">
            {items.map((l) => <CartItem key={l.id} line={l} reread={reread} />)}
          </ul>
          <p className="mt-4 text-lg font-semibold">상품 합계 {won(data.total ?? 0)}</p>
          {data.over_limit && <p className="mt-2 font-semibold">한 번에 주문할 수 있는 금액(20억 원)을 넘습니다. 수량을 줄이세요</p>}
          {!data.over_limit && items.every((l) => l.status === "ok") && (
            <p className="mt-4"><Link to="/checkout" className="font-semibold underline">주문하기</Link></p>
          )}
          <div className="mt-4">
            <ConfirmButton label="장바구니 비우기" title="장바구니를 비울까요?" destructive save={clear} values={null} />
          </div>
        </>
      ))}
    </main>
  );
}

/** 줄 하나. 변경과 빼기는 useSave 를 따로 쓴다(ConfirmButton 규칙). 수량 칸은 1~999 정수가 아니면 보내지 않는다(해석 14-4) — 막는 것은 서버다. */
function CartItem({ line, reread }: { line: Line; reread: () => void }) {
  const id = useId();
  const field = useRef<HTMLInputElement>(null);
  const [quantity, setQuantity] = useState(String(line.quantity ?? ""));
  const [invalid, setInvalid] = useState(false);
  const change = useSave<number>({
    send: async (n) => {
      const r = await api.POST("/api/shop/cart/items/{id}", { params: { path: { id: line.id ?? "" } }, body: { quantity: n } });
      if (r.response.status === 422) reread();
      return r;
    },
    success: "수량을 바꿨습니다",
    onSuccess: reread,
    focus: () => field.current?.focus(),
  });
  const remove = useSave({
    send: () => api.POST("/api/shop/cart/items/{id}/delete", { params: { path: { id: line.id ?? "" } } }),
    success: "장바구니에서 뺐습니다",
    onSuccess: reread,
  });
  const name = line.product_name ?? "";
  const label = `${[name, line.option_label].filter(Boolean).join(" ")} 수량`;
  const stock = line.stock ?? 0;
  const error = invalid ? QUANTITY_ERROR : change.fieldErrors.quantity;
  return (
    <li className="flex flex-col gap-2 py-4">
      {line.image_id && <img src={`/api/shop/images/${line.image_id}/thumb`} alt="" className="h-16 w-16 rounded-md object-cover" />}
      {line.product_slug ? <Link to={`/shop/p/${line.product_slug}`} className="underline [overflow-wrap:anywhere]">{name}</Link> : <span className="[overflow-wrap:anywhere]">{name}</span>}
      <span className="text-sm [overflow-wrap:anywhere]">{line.option_label}</span>
      {line.status === "unavailable" ? (
        <p className="font-semibold">판매하지 않는 상품입니다 — 빼 주세요</p>
      ) : (
        <>
          <span>{won(line.unit_price ?? 0)}</span>
          {line.status === "short" && <p className="font-semibold">{stock === 0 ? "품절" : `재고가 부족합니다(남은 수량 ${stock}개)`}</p>}
          <form
            noValidate
            className="flex items-center gap-2"
            onSubmit={(e) => {
              e.preventDefault();
              const bad = !/^[1-9]\d{0,2}$/.test(quantity);
              setInvalid(bad);
              if (bad) field.current?.focus();
              else change.save(Number(quantity));
            }}
          >
            <Input
              ref={field}
              type="number"
              min={1}
              max={Math.min(stock, MAX_QUANTITY)}
              value={quantity}
              onChange={(e) => setQuantity(e.target.value)}
              aria-label={label}
              aria-invalid={error ? true : undefined}
              aria-describedby={error ? `${id}-error` : undefined}
              className="w-24"
            />
            {/* 줄이 여럿이라 단추 이름에 상품·옵션을 싣는다(5.5). 보이는 글자 「변경」을 품는다 */}
            <Button type="submit" variant="outline" aria-label={`${label} 변경`} aria-disabled={change.pending || undefined}>
              {change.pending ? "처리 중…" : "변경"}
            </Button>
          </form>
        </>
      )}
      {/* 422 문구는 줄 상태와 함께 남는다 — 다시 읽어 수량 칸이 사라져도 보인다 */}
      {error && <p id={`${id}-error`} className="text-sm text-destructive">{error}</p>}
      <SaveAlert failure={change.failure} />
      <div className={WRAP}>
        <ConfirmButton label={`${name} 빼기`} title="장바구니에서 뺄까요?" destructive save={remove} values={null} />
      </div>
    </li>
  );
}
