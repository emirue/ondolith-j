import { zodResolver } from "@hookform/resolvers/zod";
import { useEffect, useRef, useState } from "react";
import { useForm } from "react-hook-form";
import { Link, useNavigate } from "react-router";
import { z } from "zod";
import { api } from "@/shared/api/client";
import { SaveAlert, useSave } from "@/shared/api/useSave";
import { Button } from "@/shared/ui/button";
import { Input } from "@/shared/ui/input";
import { Label } from "@/shared/ui/label";
import { clearVerifyToken, peekVerifyToken } from "./resetToken";

// 서버가 대조한다 — 여기서는 비었는지만 본다(길이 상한을 두지 않는다)
const schema = z.object({ password: z.string().min(1, "필수입니다") });
type Values = z.infer<typeof schema>;

/**
 * /verify — 이메일 확인(P-112, 1-E 스펙 7.5·7.9). 토큰은 main.tsx 가 옮겨 둔 모듈 변수에서 읽기만 하고,
 * 204·400 뒤에 비운다(422 는 다시 보낼 수 있게 남긴다). POST 는 useMutation 이 아니라 useSave 의 일반 함수다.
 */
export function VerifyPage() {
  const [invalid, setInvalid] = useState(() => !peekVerifyToken());
  const heading = useRef<HTMLHeadingElement>(null);
  const alert = useRef<HTMLDivElement>(null);
  const first = useRef(true);

  // 첫 그리기는 h1(폼) 이고, 무효는 그릴 때 알림이 받는다
  useEffect(() => {
    if (invalid) alert.current?.focus();
    else if (first.current) heading.current?.focus();
    first.current = false;
  }, [invalid]);

  return (
    <main className="mx-auto max-w-sm p-6">
      <h1 ref={heading} tabIndex={-1} className="mb-4 text-2xl font-semibold outline-none">이메일 확인</h1>
      {invalid ? (
        <div ref={alert} tabIndex={-1} role="alert" className="space-y-2 rounded-md border border-destructive p-3 text-sm text-destructive outline-none">
          <p>링크가 유효하지 않거나 이미 쓰였습니다. 이미 확인했다면 로그인하세요. 아니면 로그인을 시도해 새 확인 메일을 받으세요.</p>
          <p><Link to="/login" className="underline">로그인</Link></p>
        </div>
      ) : (
        <VerifyForm onInvalid={() => setInvalid(true)} />
      )}
    </main>
  );
}

function VerifyForm({ onInvalid }: { onInvalid: () => void }) {
  const navigate = useNavigate();
  const form = useForm<Values>({ resolver: zodResolver(schema), defaultValues: { password: "" } });
  const save = useSave<Values>({
    send: async ({ password }) => {
      const result = await api.POST("/api/account/verify", { body: { token: peekVerifyToken() ?? "", password } });
      if (result.response.ok) clearVerifyToken();
      else if (result.response.status === 400) {
        clearVerifyToken();
        onInvalid(); // 링크가 무효 — 폼을 거두고 알림을 보인다
      }
      return result;
    },
    success: "이메일을 확인했습니다. 로그인하세요.",
    noticePath: () => "/login",
    onSuccess: () => navigate("/login"),
    focus: (field) => form.setFocus(field as keyof Values),
    offline: "서버에 연결하지 못했습니다",
  });
  const error = form.formState.errors.password?.message ?? save.fieldErrors.password;
  return (
    <>
      <SaveAlert failure={save.failure} focus />
      <form onSubmit={form.handleSubmit(save.save)} noValidate className="space-y-4">
        <p>가입할 때 정한 비밀번호를 넣으면 확인이 끝납니다.</p>
        <div className="space-y-1">
          <Label htmlFor="password">비밀번호</Label>
          <Input id="password" type="password" autoComplete="current-password" aria-invalid={error ? true : undefined} aria-describedby={error ? "password-error" : undefined} {...form.register("password")} />
          {error && <p id="password-error" className="text-sm text-destructive">{error}</p>}
        </div>
        <Button type="submit" aria-disabled={save.pending || undefined} className="aria-disabled:opacity-50">
          {save.pending ? "처리 중…" : "확인"}
        </Button>
        <p className="text-sm"><Link to="/password/reset" className="underline">비밀번호가 기억나지 않으면 비밀번호 찾기</Link></p>
      </form>
    </>
  );
}
