import { zodResolver } from "@hookform/resolvers/zod";
import { useState } from "react";
import { useForm } from "react-hook-form";
import { Navigate } from "react-router";
import { z } from "zod";
import { useSite } from "@/features/home/useSite";
import { api } from "@/shared/api/client";
import { SaveAlert, useSave } from "@/shared/api/useSave";
import { useFocusOnMount } from "@/shared/lib/useFocusOnMount";
import { Button } from "@/shared/ui/button";
import { Input } from "@/shared/ui/input";
import { Label } from "@/shared/ui/label";
import { useForget, useMe } from "./useMe";

// 서버(WithdrawController)와 같은 규칙. 확인 체크는 화면에만 둔다 — 요청 본문에 싣지 않는다(3-J PJ-1)
const withdrawSchema = z.object({ password: z.string().min(1, "필수입니다").max(1000, "1000자 이하") });

type Values = z.infer<typeof withdrawSchema>;

// 모두 사실이다 — 근거는 3-J 스펙 3절
const NOTES = [
  "탈퇴하면 로그인할 수 없고, 스스로는 되돌릴 수 없습니다. 같은 이메일로 다시 가입할 수 없습니다.",
  "이메일·이름 등 계정 정보는 지워지지 않습니다. 삭제는 관리자에게 요청하세요.",
  "쓴 글은 남습니다. 다시 쓰려면 사이트 관리자에게 문의하세요.",
];
const ORDER_NOTE = "주문 내역을 볼 수 없게 되고, 주문 기록은 남습니다. 진행 중인 주문의 취소·반품·교환 신청을 온라인으로 할 수 없게 됩니다. 탈퇴 전에 끝내세요.";

/** /me/delete — 회원 탈퇴(P-110). 로그인 전은 /api/me 의 user 가 null 이다(익명에도 200). 막는 것은 서버다. */
export function MeDeletePage() {
  const heading = useFocusOnMount<HTMLHeadingElement>();
  const me = useMe();
  const user = me.data?.user;
  return (
    <main className="mx-auto max-w-lg p-6">
      <h1 ref={heading} tabIndex={-1} className="mb-4 text-2xl font-semibold outline-none">회원 탈퇴</h1>
      {me.isError && <p role="alert">내 정보를 불러오지 못했습니다</p>}
      {me.data && !user && <Navigate to="/login?next=%2Fme%2Fdelete" replace />}
      {user && <WithdrawForm />}
    </main>
  );
}

function WithdrawForm() {
  const forget = useForget();
  const orderView = useSite().data?.order_view === true;
  const [understood, setUnderstood] = useState(false);
  const form = useForm<Values>({ resolver: zodResolver(withdrawSchema), defaultValues: { password: "" } });
  const save = useSave({
    send: (body: Values) => api.POST("/api/me/withdraw", { body }),
    success: "탈퇴했습니다",
    offline: "서버에 연결하지 못했습니다",
    noticePath: () => "/",
    // 서버가 세션을 끝냈다 — 로그아웃과 같은 정리(3-J 검토 I-3)
    onSuccess: forget,
    focus: (field) => form.setFocus(field as keyof Values),
  });
  const error = form.formState.errors.password?.message ?? save.fieldErrors.password;
  return (
    <>
      <div className="mb-4 space-y-2 text-sm">
        {NOTES.map((note) => <p key={note}>{note}</p>)}
        {orderView && <p>{ORDER_NOTE}</p>}
      </div>
      <SaveAlert failure={save.failure} focus />
      <form onSubmit={form.handleSubmit(save.save)} noValidate className="space-y-4">
        <div className="space-y-1">
          <Label htmlFor="password">비밀번호</Label>
          <Input id="password" type="password" autoComplete="current-password" aria-invalid={error ? true : undefined}
            aria-describedby={error ? "password-error" : undefined} {...form.register("password")} />
          {error && <p id="password-error" className="text-sm text-destructive">{error}</p>}
        </div>
        <div className="flex items-center gap-2">
          <input id="understood" type="checkbox" checked={understood} onChange={(e) => setUnderstood(e.target.checked)} />
          <Label htmlFor="understood">스스로는 되돌릴 수 없음을 이해했습니다</Label>
        </div>
        {/* 체크 전에는 disabled — 누름도 Enter 제출도 나가지 않는다(3-J 2절) */}
        <Button type="submit" variant="destructive" disabled={!understood} aria-disabled={save.pending || undefined} className="aria-disabled:opacity-50">
          {save.pending ? "처리 중…" : "탈퇴"}
        </Button>
      </form>
    </>
  );
}
