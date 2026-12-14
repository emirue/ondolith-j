import { useQuery, useQueryClient } from "@tanstack/react-query";
import { useRef, useState } from "react";
import { useParams } from "react-router";
import { api } from "@/shared/api/client";
import { LoadError, LoadFailure } from "@/shared/api/load";
import type { components } from "@/shared/api/schema";
import { SaveAlert, useSave } from "@/shared/api/useSave";
import { Button } from "@/shared/ui/button";
import { Input } from "@/shared/ui/input";
import { Label } from "@/shared/ui/label";
import { useNotice } from "@/shared/ui/notice";

type PickInput = components["schemas"]["PickInput"];
type PickResult = components["schemas"]["PickResult"];

/** 목록 GET 의 404·409(서버 detail 과 같은 글자) */
const LOAD: Record<number, string> = { 404: "주문을 찾을 수 없습니다", 409: "피킹할 수 있는 주문이 아닙니다" };

/**
 * /admin/shop/orders/:orderNo/pick — 피킹 대조(A-516). 서버는 아무 행도 바꾸지 않고, 센 수량은 화면이 들고 다닌다(3-I PI-8).
 * 센 수량은 서버 응답의 counted 로만 바꾼다(화면이 더하지 않는다). 새로 고치면 사라진다(RI-2).
 * 422·429 뒤에도 센 수량은 그대로다. 422·409 뒤에는 목록을 다시 읽는다 — 그 사이 환불로 남은 수량이 바뀌었을 수 있다. errors.counted 면 처음부터 다시 센다.
 * 스캔 칸은 잠그지 않는다 — 스캐너 입력이 칸을 잃지 않게. 두 번째 제출은 useSave 가 막는다.
 */
export function PickPage() {
  const { orderNo = "" } = useParams();
  const queries = useQueryClient();
  const notice = useNotice();
  const key = ["admin", "shop", "pick", orderNo];
  const lines = useQuery({
    queryKey: key,
    // 떠나면 지운다 — 로그아웃 뒤 같은 탭의 다른 계정에게 앞 사람의 값이 응답 전에 보이지 않게
    gcTime: 0,
    queryFn: async () => {
      const { data, response } = await api.GET("/api/admin/shop/orders/{orderNo}/pick", { params: { path: { orderNo } } });
      if (!response.ok || !data) throw new LoadError(response.status);
      return data;
    },
  });
  const [counted, setCounted] = useState<Record<string, number>>({});
  const [code, setCode] = useState("");
  const [quantity, setQuantity] = useState("1");
  const scan = useRef<HTMLInputElement>(null);
  const save = useSave<PickInput, PickResult>({
    send: async (body) => {
      try {
        const r = await api.POST("/api/admin/shop/orders/{orderNo}/pick", { params: { path: { orderNo } }, body });
        if (r.response.status === 422 || r.response.status === 409) void queries.invalidateQueries({ queryKey: key });
        if ((r.error as { errors?: { counted?: string } } | undefined)?.errors?.counted) setCounted({});
        return r;
      } finally {
        scan.current?.focus();
      }
    },
    // 완료가 아닌 통과의 문구(스펙에 없음 — 사용자 확인 항목)
    success: "스캔을 반영했습니다",
    onSuccess: (data) => {
      setCounted(data?.counted ?? {});
      if (data?.complete) notice.show("전 품목 대조 완료");
    },
  });
  const errors = save.fieldErrors;
  return (
    <>
      <h2 className="mb-4 text-xl font-semibold">피킹 대조</h2>
      <p className="mb-4">주문번호 {orderNo}</p>
      {lines.isError && <LoadFailure error={lines.error} failed={LOAD[lines.error instanceof LoadError ? lines.error.status : 0] ?? "피킹 목록을 불러오지 못했습니다"} />}
      <SaveAlert failure={save.failure} />
      {errors.counted && <p role="alert" className="my-4 text-sm text-destructive">{errors.counted}</p>}
      <form
        className="my-4 flex flex-wrap items-end gap-2"
        onSubmit={(e) => {
          e.preventDefault();
          // 보낸 뒤 스캔 칸을 비우고 수량을 1로 — 다음 스캔을 바로 받는다.
          // ponytail: 응답 전의 두 번째 스캔은 버려진다(센 수량이 늘지 않아 다시 스캔한다). 스캐너가 응답보다 빠른 일이 실제로 보이면 대기열을 둔다
          save.save({ code, quantity: quantity.trim() === "" ? undefined : Number(quantity), counted });
          setCode("");
          setQuantity("1");
        }}
      >
        <div className="space-y-1">
          <Label htmlFor="pick-code">코드</Label>
          {/* 스캐너가 Enter 로 끝낸다 — 검색창처럼 바로 받는다 */}
          <Input
            ref={scan}
            id="pick-code"
            autoFocus
            autoComplete="off"
            value={code}
            onChange={(e) => setCode(e.target.value)}
            {...(errors.code ? { "aria-invalid": true as const, "aria-describedby": "pick-code-error" } : {})}
          />
          {errors.code && <p id="pick-code-error" className="text-sm text-destructive">{errors.code}</p>}
        </div>
        <div className="space-y-1">
          <Label htmlFor="pick-quantity">수량</Label>
          <Input
            id="pick-quantity"
            type="number"
            min={1}
            max={999}
            className="w-24"
            value={quantity}
            onChange={(e) => setQuantity(e.target.value)}
            {...(errors.quantity ? { "aria-invalid": true as const, "aria-describedby": "pick-quantity-error" } : {})}
          />
          {errors.quantity && <p id="pick-quantity-error" className="text-sm text-destructive">{errors.quantity}</p>}
        </div>
        <Button type="submit" variant="outline">대조</Button>
      </form>
      {lines.data && (
        <div tabIndex={0} role="region" aria-label="피킹 품목 표" className="overflow-x-auto">
          <table aria-label="피킹 품목" className="w-full text-left text-sm">
            <thead>
              <tr>{["상품", "조합", "남은 수량", "센 수량"].map((h) => <th key={h} scope="col">{h}</th>)}</tr>
            </thead>
            <tbody>
              {(lines.data.lines ?? []).map((l) => (
                <tr key={l.variant_id}>
                  <td className="[overflow-wrap:anywhere]">{l.product_name}</td>
                  <td className="[overflow-wrap:anywhere]">{l.option_label}</td>
                  <td>{l.quantity}</td>
                  <td>{counted[l.variant_id ?? ""] ?? 0}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
    </>
  );
}
