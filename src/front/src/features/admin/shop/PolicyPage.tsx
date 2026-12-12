import { zodResolver } from "@hookform/resolvers/zod";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { useForm } from "react-hook-form";
import { z } from "zod";
import { api } from "@/shared/api/client";
import { LoadError, LoadFailure } from "@/shared/api/load";
import type { components } from "@/shared/api/schema";
import { SaveAlert, useSave } from "@/shared/api/useSave";
import { useFocusOnMount } from "@/shared/lib/useFocusOnMount";
import { won } from "@/shared/lib/won";
import { Button } from "@/shared/ui/button";
import { Input } from "@/shared/ui/input";
import { Label } from "@/shared/ui/label";
import { MAX_AMOUNT, wholeText } from "./ProductEditPage";

type Policy = components["schemas"]["PolicyView"];

const KEY = ["admin", "shop", "policy"];
// 상품 기본가와 같은 정수 칸(스펙 6.5) — 쉼표는 떼고, 소수·지수는 칸 오류, 범위는 서버 Money.priceError 와 같다
const policySchema = z.object({ shipping_flat_fee: wholeText(0, MAX_AMOUNT), shipping_free_threshold: wholeText(0, MAX_AMOUNT) });
type Values = z.infer<typeof policySchema>;

const FIELDS = [
  { name: "shipping_flat_fee", label: "주문 배송비" },
  { name: "shipping_free_threshold", label: "무료 배송 기준액(0 이면 늘 유료)" },
] as const;

/** 서버 Money.shippingFee 와 같은 판정 — 기준액 0 이면 늘 유료, 상품 합계가 기준액 이상이면 무료. */
function preview(fee: number, threshold: number) {
  if (fee === 0) return "배송비 없음";
  if (threshold === 0) return `주문마다 배송비 ${won(fee)}(기준액 0 — 늘 유료)`;
  return `상품 합계 ${won(threshold)} 이상이면 배송비 무료, 아래면 ${won(fee)}`;
}

/** /admin/shop/policy — 커머스 정책(A-512 의 배송 칸 둘, 3-C 6.5). 재인증하지 않는다(R-13). */
export function PolicyPage() {
  const heading = useFocusOnMount<HTMLHeadingElement>();
  const policy = useQuery({
    queryKey: KEY,
    // 떠나면 지운다 — 로그아웃 뒤 같은 탭의 다른 계정에게 앞 사람의 값이 응답 전에 보이지 않게
    gcTime: 0,
    queryFn: async () => {
      const { data, response } = await api.GET("/api/admin/shop/policy");
      if (!response.ok || !data) throw new LoadError(response.status);
      return data;
    },
  });
  return (
    <>
      <h2 ref={heading} tabIndex={-1} className="mb-4 text-xl font-semibold outline-none">커머스 정책</h2>
      {policy.isError && <LoadFailure error={policy.error} failed="커머스 정책을 불러오지 못했습니다" />}
      {policy.data && <PolicyForm policy={policy.data} />}
    </>
  );
}

function PolicyForm({ policy }: { policy: Policy }) {
  const queries = useQueryClient();
  const form = useForm<Values>({
    resolver: zodResolver(policySchema),
    defaultValues: { shipping_flat_fee: String(policy.shipping_flat_fee ?? 0), shipping_free_threshold: String(policy.shipping_free_threshold ?? 0) },
  });
  const save = useSave({
    send: (v: Values) =>
      api.POST("/api/admin/shop/policy", { body: { shipping_flat_fee: Number(v.shipping_flat_fee), shipping_free_threshold: Number(v.shipping_free_threshold) } }),
    success: "커머스 정책을 저장했습니다",
    onSuccess: () => void queries.invalidateQueries({ queryKey: KEY }),
    focus: (field) => form.setFocus(field as keyof Values),
  });
  const now = policySchema.safeParse(form.watch());
  return (
    <form onSubmit={form.handleSubmit(save.save)} noValidate className="max-w-lg space-y-4">
      <SaveAlert failure={save.failure} />
      {FIELDS.map(({ name, label }) => {
        const error = form.formState.errors[name]?.message ?? save.fieldErrors[name];
        return (
          <div key={name} className="space-y-1">
            <Label htmlFor={name}>{label}</Label>
            <Input id={name} inputMode="numeric" autoComplete="off" aria-invalid={error ? true : undefined} aria-describedby={error ? `${name}-error` : undefined} {...form.register(name)} />
            {error && <p id={`${name}-error`} className="text-sm text-destructive">{error}</p>}
          </div>
        );
      })}
      {now.success && <p className="text-sm">미리보기: {preview(Number(now.data.shipping_flat_fee), Number(now.data.shipping_free_threshold))}</p>}
      <Button type="submit" aria-disabled={save.pending || undefined} className="aria-disabled:opacity-50">
        {save.pending ? "처리 중…" : "저장"}
      </Button>
    </form>
  );
}
