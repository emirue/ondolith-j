import { zodResolver } from "@hookform/resolvers/zod";
import { useQueryClient } from "@tanstack/react-query";
import { useEffect } from "react";
import { get, useForm, type FieldPath } from "react-hook-form";
import { z } from "zod";
import { useMe } from "@/features/auth/useMe";
import { api } from "@/shared/api/client";
import type { components } from "@/shared/api/schema";
import { SaveAlert, useSave } from "@/shared/api/useSave";
import { won } from "@/shared/lib/won";
import { Input } from "@/shared/ui/input";
import { Button } from "@/shared/ui/button";
import { wholeText } from "./ProductEditPage";

type ProductDetail = components["schemas"]["ProductDetail"];
type OptionGroup = components["schemas"]["OptionGroup"];
type VariantItem = components["schemas"]["VariantItem"];
type VariantEdit = components["schemas"]["VariantEdit"];

/** 서버 Money.MAX_AMOUNT·int 범위와 같은 값 */
const MAX_AMOUNT = 2_000_000_000;
const INT_MIN = -2147483648;
const INT_MAX = 2147483647;

/**
 * 조합 라벨(서버 Options.label 과 같은 규칙). 지금 옵션의 곱에 들면 그룹 순서, 아니면 키의 UTF-16 코드 단위 순으로 값을 「 / 」로 잇는다.
 * {} 는 「옵션 없음」이다.
 */
export function label(groups: OptionGroup[], values: Record<string, string>): string {
  const keys = Object.keys(values);
  if (keys.length === 0) return "옵션 없음";
  const contains = keys.length === groups.length && groups.every((g) => g.name !== undefined && g.name in values && (g.values ?? []).includes(values[g.name]!));
  return (contains ? groups.map((g) => g.name ?? "") : [...keys].sort()).map((k) => values[k]).join(" / ");
}

// 칸 이름은 서버 422 의 키(variants.<id>.<칸>) 그대로다 — 그 칸 옆에 보이고 초점이 간다
const rowSchema = z.object({
  sku: z.string(),
  barcode: z.string(),
  price_delta: wholeText(-MAX_AMOUNT, MAX_AMOUNT),
  // 빈 값은 0 이다(스펙 5.4)
  stock_delta: z.string().overwrite((v) => (v.trim() === "" ? "0" : v)).pipe(wholeText(INT_MIN, INT_MAX)),
  hidden: z.boolean(),
});
const variantsSchema = z.object({ variants: z.record(z.string(), rowSchema) });
type Values = z.infer<typeof variantsSchema>;
type Row = Values["variants"][string];

const valuesOf = (p: ProductDetail): Values => ({
  variants: Object.fromEntries((p.variants ?? []).map((v) => [v.id ?? "", { sku: v.sku ?? "", barcode: v.barcode ?? "", price_delta: String(v.price_delta ?? 0), stock_delta: "", hidden: !v.is_visible }])),
});

/** 바뀐 행만 보낸다. 칸은 통째로 싣는다(빠진 sku·barcode 는 서버에서 지움이다). 재고는 증감으로만 — stock 키가 없다(A2-3). */
function edits(variants: VariantItem[], values: Values): VariantEdit[] {
  return variants.flatMap((v) => {
    const r = values.variants[v.id ?? ""];
    if (!r) return [];
    const delta = Number(r.stock_delta);
    const changed = r.sku !== (v.sku ?? "") || r.barcode !== (v.barcode ?? "") || Number(r.price_delta) !== v.price_delta || delta !== 0 || r.hidden !== !v.is_visible;
    return changed ? [{ id: v.id, sku: r.sku, barcode: r.barcode, price_delta: Number(r.price_delta), hidden: r.hidden, ...(delta !== 0 && { stock_delta: delta }) }] : [];
  });
}

/**
 * 조합 표(A-503 뒤 절반). 저장이 성공하면 상세를 다시 읽고 조정 칸을 비운다.
 * 연결 실패·5xx 도 다시 읽고 비운다(R-6, 해석 9) — 저장됐는지 모른다. 같은 조정을 그대로 다시 보내 두 번 반영되는 길을 줄인다.
 * 4xx 는 서버가 거절했다는 뜻이라 칸을 남긴다. 곱 밖 조합은 <details> 안에 같은 열로 두고 판매 중지 칸을 끈다.
 */
export function ProductVariants({ product }: { product: ProductDetail }) {
  const queries = useQueryClient();
  const manage = useMe().data?.can?.["product.manage"] === true;
  const key = ["admin", "shop", "product", product.id];
  const form = useForm<Values>({ resolver: zodResolver(variantsSchema), defaultValues: valuesOf(product) });
  const variants = product.variants ?? [];
  // 다른 칸(옵션 저장)이 조합을 바꾸면 다시 채운다 — 사진·기본 정보 저장은 조합이 그대로라 고치던 칸이 남는다
  useEffect(() => form.reset(valuesOf(product)), [JSON.stringify(variants)]);
  // 다시 읽은 값으로 채운다. 다시 읽기가 실패하거나 같은 값이어도 조정 칸은 빈다
  const reread = async () => {
    await queries.refetchQueries({ queryKey: key });
    form.reset(valuesOf(queries.getQueryData<ProductDetail>(key) ?? product));
  };
  const save = useSave<Values>({
    send: async (v) => {
      let r;
      try {
        r = await api.POST("/api/admin/shop/products/{id}/variants", { params: { path: { id: product.id ?? "" } }, body: { variants: edits(variants, v) } });
      } catch (e) {
        await reread();
        throw e;
      }
      if (r.response.status >= 500) {
        await reread();
        throw new Error(`variants ${r.response.status}`);
      }
      if (r.response.ok) await reread();
      return r;
    },
    success: "조합을 저장했습니다",
    offline: "저장했는지 확인하지 못했습니다. 다시 읽은 재고를 확인한 뒤 조정하세요",
    focus: (field) => form.setFocus(field as FieldPath<Values>),
  });
  const groups = product.options ?? [];
  const base = product.base_price ?? 0;
  const errors = form.formState.errors;
  const table = (rows: VariantItem[], name: string) => (
    <table aria-label={name} className="w-full text-left text-sm">
      <thead>
        <tr>
          {["조합", "SKU", "바코드", "가격 차액", "단가", "재고", "재고 조정", "판매 중지"].map((h) => <th key={h} scope="col" className="px-1">{h}</th>)}
        </tr>
      </thead>
      <tbody>
        {rows.map((v) => {
          const name = label(groups, v.option_values ?? {});
          const path = (f: keyof Row) => `variants.${v.id}.${f}` as FieldPath<Values>;
          const error = (f: keyof Row): string | undefined => (get(errors, path(f)) as { message?: string } | undefined)?.message ?? save.fieldErrors[path(f)];
          const cell = (f: "sku" | "barcode" | "price_delta" | "stock_delta", title: string) => (
            <td className="px-1 align-top">
              <Input
                aria-label={`${name} ${title}`}
                autoComplete="off"
                className="min-w-24"
                {...(error(f) ? { "aria-invalid": true as const, "aria-describedby": `${path(f)}-error` } : {})}
                {...form.register(path(f))}
              />
              {error(f) && <p id={`${path(f)}-error`} className="text-sm text-destructive">{error(f)}</p>}
            </td>
          );
          return (
            <tr key={v.id}>
              <td className="px-1 align-top [overflow-wrap:anywhere]">{name}</td>
              {cell("sku", "SKU")}
              {cell("barcode", "바코드")}
              {cell("price_delta", "가격 차액")}
              <td className="px-1 align-top whitespace-nowrap">{won(base + (v.price_delta ?? 0))}</td>
              <td className="px-1 align-top whitespace-nowrap">{v.stock}{v.stock === 0 && v.is_visible && " 품절"}</td>
              {cell("stock_delta", "재고 조정")}
              <td className="px-1 align-top">
                {/* 곱 밖 조합은 판매를 다시 열 수 없다(서버 422) — 칸을 끄고 폼 값은 읽은 값 그대로 둔다 */}
                {v.in_options ? (
                  <input type="checkbox" aria-label={`${name} 판매 중지`} {...form.register(path("hidden"))} />
                ) : (
                  <input type="checkbox" aria-label={`${name} 판매 중지`} checked={!v.is_visible} disabled readOnly />
                )}
                {error("hidden") && <p className="text-sm text-destructive">{error("hidden")}</p>}
              </td>
            </tr>
          );
        })}
      </tbody>
    </table>
  );
  // 곱 차례(그룹 차례, 그룹 안 값 차례)로 놓는다 — 한 옵션 저장이 만든 조합은 created_at 이 같고 id 가 무작위라 서버 차례가 이 차례가 아니다
  const rank = (v: VariantItem) => groups.map((g) => (g.values ?? []).indexOf(v.option_values?.[g.name ?? ""] ?? ""));
  const listed = variants.filter((v) => v.in_options).sort((a, b) => {
    const y = rank(b);
    return rank(a).map((n, i) => n - y[i]!).find((d) => d !== 0) ?? 0;
  });
  const dropped = variants.filter((v) => !v.in_options);
  return (
    <section aria-labelledby="variants-heading" className="mb-8">
      <h3 id="variants-heading" className="mb-2 text-lg font-semibold">조합</h3>
      <form onSubmit={form.handleSubmit(save.save)} noValidate className="space-y-4">
        <SaveAlert failure={save.failure} />
        {save.fieldErrors.variants && <p className="text-sm text-destructive">{save.fieldErrors.variants}</p>}
        {/* fieldset 은 기본 min-width 가 내용 너비라 표 상자를 넓힌다 — min-w-0 으로 표만 민다 */}
        <fieldset disabled={!manage} className="min-w-0 space-y-4">
          {/* 좁은 화면에서는 표만 옆으로 민다 — 키보드로도 움직이게 초점을 받는다(스펙 5.5) */}
          <div tabIndex={0} role="region" aria-label="조합 표" className="overflow-x-auto">
            {table(listed, "조합")}
          </div>
          {dropped.length > 0 && (
            <details>
              <summary>옵션에서 빠진 조합(판매 중지)</summary>
              <div tabIndex={0} role="region" aria-label="옵션에서 빠진 조합 표" className="overflow-x-auto">
                {table(dropped, "옵션에서 빠진 조합")}
              </div>
            </details>
          )}
        </fieldset>
        {manage && (
          <Button type="submit" aria-disabled={save.pending || undefined} className="aria-disabled:opacity-50">
            {save.pending ? "처리 중…" : "조합 저장"}
          </Button>
        )}
      </form>
    </section>
  );
}
