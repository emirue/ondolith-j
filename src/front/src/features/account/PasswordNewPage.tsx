import { zodResolver } from "@hookform/resolvers/zod";
import { useQueryClient } from "@tanstack/react-query";
import { useEffect, useRef, useState } from "react";
import { useForm } from "react-hook-form";
import { Link, useNavigate } from "react-router";
import { z } from "zod";
import { api } from "@/shared/api/client";
import { SaveAlert, useSave } from "@/shared/api/useSave";
import { passwordSchema } from "@/shared/lib/password";
import { Button } from "@/shared/ui/button";
import { Input } from "@/shared/ui/input";
import { Label } from "@/shared/ui/label";
import { clearResetToken, peekResetToken } from "./resetToken";

// 서버(P-105)와 같은 규칙. 확인 칸은 프런트만 본다 — 요청 본문에 싣지 않는다
const newPasswordSchema = z
  .object({ password: passwordSchema, password_confirm: z.string() })
  .refine((v) => v.password === v.password_confirm, { path: ["password_confirm"], message: "비밀번호 확인이 다릅니다" });

type Values = z.infer<typeof newPasswordSchema>;
type Status = "checking" | "form" | "invalid" | "offline";

const HINT = "10자 이상, 72바이트 이하(한글은 약 24자). 정하면 이 계정의 다른 로그인은 모두 끊깁니다.";

/**
 * /password/new — 새 비밀번호(P-105, 1-E 스펙 6.13.4). 토큰은 main.tsx 가 옮겨 둔 모듈 변수에서 읽기만 하고,
 * 옮기기 POST(204 면 서버가 HttpOnly 쿠키를 건다)의 응답이 오면 어느 쪽이든 비운다. POST 는 useMutation 이 아니라 일반 함수다.
 */
export function PasswordNewPage() {
  const [status, setStatus] = useState<Status>(() => (peekResetToken() ? "checking" : "invalid"));
  const heading = useRef<HTMLHeadingElement>(null);
  const alert = useRef<HTMLDivElement>(null);
  const first = useRef(true);

  useEffect(() => {
    const token = peekResetToken();
    if (!token) return;
    let live = true; // StrictMode 의 첫 효과는 응답을 버린다 — 토큰은 그래도 응답 뒤에 비운다
    api
      .POST("/api/account/password/token", { body: { token } })
      .then(({ response }) => live && setStatus(response.status === 204 ? "form" : response.status === 400 ? "invalid" : "offline"))
      .catch(() => live && setStatus("offline"))
      .finally(clearResetToken);
    return () => {
      live = false;
    };
  }, []);

  // 첫 그리기는 h1 (확인 중), 폼으로 바뀔 때는 옮기지 않고, 무효·연결 실패 알림은 그릴 때 받는다
  useEffect(() => {
    if (status === "invalid" || status === "offline") alert.current?.focus();
    else if (first.current && status === "checking") heading.current?.focus();
    first.current = false;
  }, [status]);

  return (
    <main className="mx-auto max-w-lg p-6">
      <h1 ref={heading} tabIndex={-1} className="mb-4 text-2xl font-semibold outline-none">새 비밀번호 정하기</h1>
      {status === "checking" && <p>링크를 확인하는 중입니다…</p>}
      {status === "invalid" && (
        <div ref={alert} tabIndex={-1} role="alert" className="space-y-2 rounded-md border border-destructive p-3 text-sm text-destructive outline-none">
          <p>링크가 유효하지 않거나 만료되었습니다.</p>
          <p>아직 쓰지 않은 링크라면 메일의 링크를 다시 여세요. 아니면 비밀번호 찾기에서 새 링크를 받으세요.</p>
          <p><Link to="/password/reset" className="underline">비밀번호 찾기</Link></p>
        </div>
      )}
      {status === "offline" && (
        <div ref={alert} tabIndex={-1} role="alert" className="rounded-md border border-destructive p-3 text-sm text-destructive outline-none">
          링크를 확인하지 못했습니다. 연결을 확인한 뒤 메일의 링크를 다시 여세요.
        </div>
      )}
      {status === "form" && <NewPasswordForm onInvalid={() => setStatus("invalid")} />}
    </main>
  );
}

function NewPasswordForm({ onInvalid }: { onInvalid: () => void }) {
  const navigate = useNavigate();
  const queries = useQueryClient();
  const form = useForm<Values>({ resolver: zodResolver(newPasswordSchema), defaultValues: { password: "", password_confirm: "" } });
  // useSave 는 useMutation 을 쓰지 않는다 — 비밀번호가 변경 캐시에 남지 않는다
  const save = useSave<Values>({
    send: async ({ password }) => {
      const result = await api.POST("/api/account/password/complete", { body: { password } });
      if (result.response.status === 400) onInvalid(); // 링크가 그새 무효 — 폼을 거두고 알림을 보인다
      return result;
    },
    success: "비밀번호를 정했습니다. 새 비밀번호로 로그인하세요.",
    noticePath: () => "/login",
    onSuccess: () => {
      queries.invalidateQueries({ queryKey: ["me"] }); // 같은 브라우저의 옛 로그인이 머리글에 남지 않게(그 세션은 서버에서 끝났다)
      navigate("/login");
    },
    focus: (field) => form.setFocus(field as keyof Values),
    offline: "서버에 연결하지 못했습니다",
  });
  const field = (name: keyof Values, label: string, hint?: string) => {
    const error = form.formState.errors[name]?.message ?? save.fieldErrors[name];
    const described = [hint && `${name}-hint`, error && `${name}-error`].filter(Boolean).join(" ") || undefined;
    return (
      <div className="space-y-1">
        <Label htmlFor={name}>{label}</Label>
        <Input id={name} type="password" autoComplete="new-password" aria-invalid={error ? true : undefined} aria-describedby={described} {...form.register(name)} />
        {hint && <p id={`${name}-hint`} className="text-sm text-muted-foreground">{hint}</p>}
        {error && <p id={`${name}-error`} className="text-sm text-destructive">{error}</p>}
      </div>
    );
  };
  return (
    <>
      <SaveAlert failure={save.failure} focus />
      <form onSubmit={form.handleSubmit(save.save)} noValidate className="space-y-4">
        <p>회원가입 메일의 링크로 왔다면 여기서 비밀번호를 정하면 가입이 끝납니다.</p>
        {field("password", "새 비밀번호", HINT)}
        {field("password_confirm", "새 비밀번호 확인")}
        <Button type="submit" aria-disabled={save.pending || undefined} className="aria-disabled:opacity-50">
          {save.pending ? "처리 중…" : "비밀번호 정하기"}
        </Button>
      </form>
    </>
  );
}
