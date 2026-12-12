import { zodResolver } from "@hookform/resolvers/zod";
import { onlineManager, useQuery, useQueryClient } from "@tanstack/react-query";
import { useEffect, useRef, useState } from "react";
import { useForm } from "react-hook-form";
import { Link } from "react-router";
import { z } from "zod";
import { useMe } from "@/features/auth/useMe";
import { api } from "@/shared/api/client";
import { LoadError } from "@/shared/api/load";
import type { components } from "@/shared/api/schema";
import { SaveAlert, useSave } from "@/shared/api/useSave";
import { emailSchema } from "@/shared/lib/email";
import { nameSchema, stripSiteName } from "@/shared/lib/siteName";
import { useFocusOnMount } from "@/shared/lib/useFocusOnMount";
import { won } from "@/shared/lib/won";
import { Button } from "@/shared/ui/button";
import { Input } from "@/shared/ui/input";
import { Label } from "@/shared/ui/label";

type OrderInput = components["schemas"]["OrderInput"];
type Created = components["schemas"]["OrderCreated"];

/** 서버 CheckoutController 와 같은 글자 */
const EMPTY = "장바구니가 비었습니다";
const OVER_LIMIT = "한 번에 주문할 수 있는 금액(20억 원)을 넘습니다. 수량을 줄이세요";
const PHONE = "숫자와 - 만 쓸 수 있습니다(숫자 8~15개)";

// 서버 칸 검사(C-10)와 같은 정규식·문구로 보내기 전에 본다(계획 Ruling 후보 3) — 막는 것은 서버다
const digits = (v: string) => v.replace(/-/g, "").length;
const phone = z.string().overwrite(stripSiteName).refine((v) => /^[0-9-]{1,20}$/.test(v) && digits(v) >= 8 && digits(v) <= 15, PHONE);
const optional = z.string().overwrite(stripSiteName).max(200, "200자 이하");
const schemaFor = (member: boolean, required: string[]) =>
  z.object({
    orderer_email: member ? z.string() : emailSchema,
    orderer_phone: phone,
    receiver_name: nameSchema(100),
    receiver_phone: phone,
    postcode: z.string().overwrite(stripSiteName).regex(/^[0-9]{5}$/, "숫자 5자리로 입력하세요"),
    address1: nameSchema(200),
    address2: optional,
    delivery_memo: optional,
    agreed_terms: z.array(z.string()).refine((ids) => required.every((id) => ids.includes(id)), "필수 약관에 동의해 주세요"),
  });
type Values = z.infer<ReturnType<typeof schemaFor>>;

// 칸 이름은 API 키 그대로다 — 서버 422 의 errors 키가 그 칸 아래에 보인다. 우편번호는 글자 칸이다(앞자리 0)
const EMAIL = { name: "orderer_email", label: "이메일", type: "email", autoComplete: "email" } as const;
const ORDERER_PHONE = { name: "orderer_phone", label: "전화", type: "tel", autoComplete: "tel" } as const;
const RECEIVER = [
  { name: "receiver_name", label: "이름", type: "text", autoComplete: "shipping name" },
  { name: "receiver_phone", label: "전화", type: "tel", autoComplete: "shipping tel" },
  { name: "postcode", label: "우편번호", type: "text", autoComplete: "shipping postal-code", inputMode: "numeric" },
  { name: "address1", label: "주소", type: "text", autoComplete: "shipping address-line1" },
  { name: "address2", label: "상세 주소", type: "text", autoComplete: "shipping address-line2" },
  { name: "delivery_memo", label: "배송 요청사항", type: "text", autoComplete: "off" },
] as const;
type Field = typeof EMAIL | typeof ORDERER_PHONE | (typeof RECEIVER)[number];

const fee = (n?: number) => (n ? won(n) : "무료");

/**
 * /checkout — 주문서(P-405, 3-C 6.3). 금액은 서버가 정한다 — 본문은 받을 칸 아홉뿐이고(회원은 이메일을 빼 여덟) 금액 키가 없다.
 * 빈 장바구니·살 수 없는 줄·20억이면 폼을 그리지 않는다. 201 이면 폼 자리에 접수 패널(응답의 금액과 「결제하기」 — 3-D PD-24 가 R-19 를 바꿨다)이고,
 * 409·422 면 서버 문구를 보이고 주문서를 다시 읽는다(폼 값은 남는다). 주문서 503(결제 사용 안 함)이면 안내만이다.
 */
export function CheckoutPage() {
  const heading = useFocusOnMount<HTMLHeadingElement>();
  const panel = useRef<HTMLDivElement>(null);
  const queries = useQueryClient();
  const user = useMe().data?.user;
  const checkout = useQuery({
    queryKey: ["shop", "checkout"],
    queryFn: async ({ signal }) => {
      const { data, response } = await api.GET("/api/shop/checkout", { signal });
      if (!response.ok || !data) throw new LoadError(response.status);
      return data;
    },
  });
  const [created, setCreated] = useState<Created | null>(null);
  const terms = checkout.data?.terms ?? [];
  const form = useForm<Values>({
    resolver: zodResolver(schemaFor(Boolean(user), terms.filter((t) => t.is_required).map((t) => t.id ?? ""))),
    defaultValues: { orderer_email: "", orderer_phone: "", receiver_name: "", receiver_phone: "", postcode: "", address1: "", address2: "", delivery_memo: "", agreed_terms: [] },
  });
  const reread = () => {
    void queries.invalidateQueries({ queryKey: ["shop", "checkout"] });
    void queries.invalidateQueries({ queryKey: ["shop", "cart"] });
  };
  const save = useSave<OrderInput, Created>({
    send: async (body) => {
      const r = await api.POST("/api/shop/orders", { body });
      if (r.response.status === 409 || r.response.status === 422) reread();
      // C-12: 첫 응답을 잃고 다시 보낸 주문은 빈 장바구니 409 다 — 앞 주문이 접수됐을 수 있다
      if (r.response.status === 409 && r.error?.detail === EMPTY) return { ...r, error: { ...r.error, detail: `${EMPTY}. 방금 주문했다면 접수된 것입니다` } };
      return r;
    },
    success: "주문을 접수했습니다",
    onSuccess: (data) => {
      setCreated(data ?? {});
      reread();
    },
    focus: (name) => form.setFocus(name as keyof Values),
  });

  // R-26: 비회원 주문은 커밋 뒤 세션 ID 를 바꾼다. 같은 세션의 다른 요청이 겹쳐 끝나면 옛 ID 를 되써 장바구니 키를 잃는다(spring-session-jdbc 4.1.1 실측).
  // 보내기 직전에 떠 있는 조회를 끊고(onSubmit), 보내는 동안은 온라인 상태를 꺼 새 조회를 멈췄다가 끝난 뒤 이어 간다.
  // ponytail: 끊는 것은 브라우저 쪽뿐이라 이미 서버에 닿은 GET 은 세션을 쓸 수 있다(추정). 온라인 끄기는 다시 그린 뒤라 POST 보다 늦다.
  // 다른 탭·새 창(약관 본문 보기)·이미지 요청도 막지 못한다 — 3-D 가 grant 를 세션에 붙일 때 다시 본다
  useEffect(() => {
    if (!save.pending) return;
    onlineManager.setOnline(false);
    return () => onlineManager.setOnline(true);
  }, [save.pending]);

  useEffect(() => {
    if (created) panel.current?.focus();
  }, [created]);

  const field = ({ name, label, ...input }: Field) => {
    const error = form.formState.errors[name]?.message ?? save.fieldErrors[name];
    return (
      <div key={name} className="space-y-1">
        <Label htmlFor={name}>{label}</Label>
        <Input id={name} {...input} aria-invalid={error ? true : undefined} aria-describedby={error ? `${name}-error` : undefined} {...form.register(name)} />
        {error && <p id={`${name}-error`} className="text-sm text-destructive">{error}</p>}
      </div>
    );
  };
  const agreeError = form.formState.errors.agreed_terms?.message ?? save.fieldErrors.agreed_terms;
  // 다시 읽은 주문서에서 사라진 약관(바뀐 버전)은 보내지 않는다
  const onSubmit = form.handleSubmit(({ orderer_email, agreed_terms, ...rest }) => {
    void queries.cancelQueries(); // R-26: 떠 있는 조회를 끊는다(위 effect)
    save.save({ ...(user ? {} : { orderer_email }), ...rest, agreed_terms: agreed_terms.filter((id) => terms.some((t) => t.id === id)) });
  });

  const data = checkout.data;
  const items = data?.items ?? [];
  return (
    <main className="mx-auto max-w-3xl p-6">
      <h1 ref={heading} tabIndex={-1} className="mb-4 text-2xl font-semibold outline-none">주문서</h1>
      <SaveAlert failure={save.failure} focus />
      {created ? (
        <div ref={panel} tabIndex={-1} role="status" aria-labelledby="order-received" className="space-y-1 rounded-md border p-4 outline-none">
          <h2 id="order-received" className="text-lg font-semibold">주문을 접수했습니다</h2>
          <p>주문번호 {created.order_no}</p>
          <p>상품 합계 {won(created.subtotal_amount ?? 0)}</p>
          <p>배송비 {fee(created.shipping_fee)}</p>
          <p className="font-semibold">결제 금액 {won(created.total_amount ?? 0)}</p>
          <p>10분 안에 결제하지 않으면 주문이 취소되고 상품은 다시 판매됩니다</p>
          {/* 결제 문서는 SPA 밖이라 전체 이동이다(3-D 6.3) */}
          <Button type="button" className="mt-2" onClick={() => window.location.assign(`/pay.html?order=${encodeURIComponent(created.order_no ?? "")}`)}>결제하기</Button>
        </div>
      ) : checkout.isError ? (
        // 고정 문구만 — 서버 오류를 되비추지 않는다(NFR-210). 503 은 결제 사용 안 함이다(3-D 6.3)
        <p role="alert">{checkout.error instanceof LoadError && checkout.error.status === 503 ? "지금은 주문을 받지 않습니다" : "주문서를 불러오지 못했습니다"}</p>
      ) : !data ? null : items.length === 0 ? (
        <>
          <p>{EMPTY}</p>
          <Link to="/shop" className="underline">상품 보러 가기</Link>
        </>
      ) : data.over_limit || items.some((l) => l.status !== "ok") ? (
        <>
          <p className="font-semibold">{data.over_limit ? OVER_LIMIT : "구매할 수 없는 상품이 있습니다"}</p>
          <Link to="/cart" className="underline">장바구니로</Link>
        </>
      ) : (
        <>
          <ul aria-label="주문 상품" className="divide-y">
            {items.map((l) => (
              <li key={l.id} className="flex flex-wrap gap-x-2 py-2">
                <span className="[overflow-wrap:anywhere]">{l.product_name}</span>{" "}
                <span className="text-sm [overflow-wrap:anywhere]">{l.option_label}</span>{" "}
                <span>{`${l.quantity}개`}</span>{" "}
                <span>{won(l.line_amount ?? 0)}</span>
              </li>
            ))}
          </ul>
          <p className="mt-4">상품 합계 {won(data.subtotal_amount ?? 0)}</p>
          <p>배송비 {fee(data.shipping_fee)}</p>
          <p className="text-lg font-semibold">결제 금액 {won(data.total_amount ?? 0)}</p>
          <form onSubmit={onSubmit} noValidate className="mt-6 max-w-lg space-y-6">
            <fieldset className="space-y-4">
              <legend className="mb-2 font-semibold">주문하는 분</legend>
              {user ? <p className="[overflow-wrap:anywhere]">이메일 {user.email}</p> : field(EMAIL)}
              {field(ORDERER_PHONE)}
            </fieldset>
            <fieldset className="space-y-4">
              <legend className="mb-2 font-semibold">받는 분</legend>
              {RECEIVER.map(field)}
            </fieldset>
            {terms.length > 0 && (
              <fieldset className="space-y-2" aria-describedby={agreeError ? "agreed_terms-error" : undefined}>
                <legend className="mb-2 font-semibold">약관 동의</legend>
                {terms.map((t) => {
                  const name = `${t.kind} (${t.version})`;
                  return (
                    <div key={t.id} className="flex flex-wrap items-center gap-x-2">
                      <input id={`terms-${t.id}`} type="checkbox" value={t.id} {...form.register("agreed_terms")} />
                      <Label htmlFor={`terms-${t.id}`} className="[overflow-wrap:anywhere]">{`[${t.is_required ? "필수" : "선택"}] ${name}`}</Label>
                      {/* 새 창이다 — 쓰던 주문서가 남는다(원문 12) */}
                      <Link to={`/shop/terms/${t.id}`} target="_blank" rel="noopener noreferrer" aria-label={`${name} 본문 보기`} className="text-sm underline">본문 보기</Link>
                    </div>
                  );
                })}
                {agreeError && <p id="agreed_terms-error" className="text-sm text-destructive">{agreeError}</p>}
              </fieldset>
            )}
            <Button type="submit" aria-disabled={save.pending || undefined} className="aria-disabled:opacity-50">
              {save.pending ? "처리 중…" : "주문하기"}
            </Button>
          </form>
        </>
      )}
    </main>
  );
}
