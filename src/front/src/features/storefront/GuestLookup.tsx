import { useQueryClient } from "@tanstack/react-query";
import { useNavigate } from "react-router";
import { api } from "@/shared/api/client";
import type { components } from "@/shared/api/schema";
import { SaveAlert, useSave } from "@/shared/api/useSave";
import { useFocusOnMount } from "@/shared/lib/useFocusOnMount";
import { Button } from "@/shared/ui/button";
import { Input } from "@/shared/ui/input";
import { Label } from "@/shared/ui/label";

type Body = components["schemas"]["GuestLookup"];

/**
 * /orders/guest — 비회원 주문 조회(P-503·P-504, 3-F 5절). 칸은 주문번호와 연락처 둘이고 친 그대로 보낸다(공백·대소문자·하이픈은 서버가 맞춘다).
 * 성공하면 서버가 세션을 옮기고 그 주문을 열어 준다 — 상세로 간다. 404 는 서버 문구(실패가 모두 같은 몸), 429 는 재시도 안내.
 */
export function GuestLookup() {
  const heading = useFocusOnMount<HTMLHeadingElement>();
  const navigate = useNavigate();
  const queries = useQueryClient();
  const save = useSave<Body, components["schemas"]["GuestFound"]>({
    send: (body) => api.POST("/api/shop/orders/guest", { body }),
    success: "주문을 찾았습니다",
    noticePath: (data) => `/orders/${encodeURIComponent(data?.order_no ?? "")}`,
    onSuccess: (data) => {
      const no = data?.order_no ?? "";
      // 이 번호로 앞서 본 「찾을 수 없습니다」가 남아 있으면 잠깐 그려진다
      queries.removeQueries({ queryKey: ["shop", "order", no] });
      navigate(`/orders/${encodeURIComponent(no)}`);
    },
  });
  return (
    <main className="mx-auto max-w-lg p-6">
      <h1 ref={heading} tabIndex={-1} className="mb-4 text-2xl font-semibold outline-none">비회원 주문 조회</h1>
      <SaveAlert failure={save.failure} focus />
      <form
        className="space-y-4"
        onSubmit={(e) => {
          e.preventDefault();
          const f = new FormData(e.currentTarget);
          save.save({ order_no: String(f.get("order_no") ?? ""), contact: String(f.get("contact") ?? "") });
        }}
      >
        <div className="space-y-1">
          <Label htmlFor="guest-order-no">주문번호</Label>
          <Input id="guest-order-no" name="order_no" required autoComplete="off" />
        </div>
        <div className="space-y-1">
          <Label htmlFor="guest-contact">주문할 때 쓴 전화번호 또는 이메일</Label>
          <Input id="guest-contact" name="contact" required autoComplete="off" />
        </div>
        <Button type="submit" aria-disabled={save.pending || undefined}>{save.pending ? "처리 중…" : "조회"}</Button>
      </form>
    </main>
  );
}
