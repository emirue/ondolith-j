import { zodResolver } from "@hookform/resolvers/zod";
import { useEffect, useRef, useState } from "react";
import { useForm } from "react-hook-form";
import { Link } from "react-router";
import { z } from "zod";
import { useSite } from "@/features/home/useSite";
import { api } from "@/shared/api/client";
import { emailSchema } from "@/shared/lib/email";
import { useFocusOnMount } from "@/shared/lib/useFocusOnMount";
import { Button } from "@/shared/ui/button";
import { Honeypot, trapped } from "@/shared/ui/Honeypot";
import { Turnstile, verified, type Human } from "@/shared/ui/Turnstile";
import { Input } from "@/shared/ui/input";
import { Label } from "@/shared/ui/label";

const schema = z.object({ email: emailSchema });
type Values = z.infer<typeof schema>;

const NO_MAIL = "이 사이트는 아직 메일을 보낼 수 없어 비밀번호를 재설정할 수 없습니다. 사이트 관리자에게 문의하세요.";

/**
 * /password/reset — 비밀번호 찾기(P-104, 1-E 스펙 6.13.3). useSave 를 쓰지 않는다: 결과가 같은 주소의 새 h1 이라
 * 성공 알림까지 띄우면 같은 말을 두 번 읽힌다. 동기 잠금·일반 함수 POST 는 여기서 직접 지킨다.
 * 결과는 어느 주소에나 같고 입력한 주소를 되비추지 않는다(계정이 없으면 「그 주소로 보냅니다」가 거짓이다).
 */
export function PasswordResetPage() {
  const [sent, setSent] = useState(false);
  return (
    <main className="mx-auto max-w-sm p-6">
      {sent ? <Sent /> : <Ask onSent={() => setSent(true)} />}
      <p className="mt-4 text-sm"><Link to="/login" className="underline">로그인으로 돌아가기</Link></p>
    </main>
  );
}

function Sent() {
  const heading = useFocusOnMount<HTMLHeadingElement>();
  return (
    <>
      <h1 ref={heading} tabIndex={-1} className="mb-4 text-2xl font-semibold outline-none">메일을 확인하세요</h1>
      <p className="mb-2">그 주소로 가입한 계정이 있으면 비밀번호를 새로 정하는 링크를 보냅니다(이용이 중지된 계정은 빼고). 링크는 30분 동안 한 번 쓸 수 있습니다.</p>
      <p>메일이 오지 않으면 스팸함을 확인하세요. 주소를 잘못 넣었다면 다시 요청하세요.</p>
    </>
  );
}

function Ask({ onSent }: { onSent: () => void }) {
  const heading = useFocusOnMount<HTMLHeadingElement>();
  const alertRef = useRef<HTMLParagraphElement>(null);
  const lock = useRef(false);
  const trap = useRef<HTMLInputElement>(null);
  const human = useRef<Human>(null);
  const site = useSite();
  const [pending, setPending] = useState(false);
  // 같은 문구가 다시 와도 초점을 다시 받게 새 객체로 둔다
  const [alert, setAlert] = useState<{ text: string } | null>(null);
  const [serverError, setServerError] = useState<string | null>(null);
  const form = useForm<Values>({ resolver: zodResolver(schema), defaultValues: { email: "" } });

  useEffect(() => {
    if (alert) alertRef.current?.focus();
  }, [alert]);
  // 그린 뒤에 옮긴다 — 칸에 aria-describedby 가 붙은 다음이라야 오류를 읽는다
  useEffect(() => {
    if (serverError) form.setFocus("email");
  }, [serverError, form]);

  const submit = form.handleSubmit(({ email }) => {
    if (lock.current) return;
    lock.current = true;
    setPending(true);
    setAlert(null);
    setServerError(null);
    api
      .POST("/api/account/password/forgot", { body: { email, ...trapped(trap), ...verified(human) } })
      .finally(() => human.current?.reset())
      .then(({ response, error }) => {
        const status = response.status;
        const problem = error as { detail?: unknown; errors?: Record<string, string> } | undefined;
        if (status === 204) return onSent();
        // 칸 없는 422 는 자동 입력 방지 확인 실패, 502 는 확인 불가다(6-G) — 서버 문구를 알림으로
        if ((status === 422 && !problem?.errors?.email || status === 502) && typeof problem?.detail === "string") setAlert({ text: problem.detail });
        else if (status === 422) setServerError(problem?.errors?.email ?? "이메일 형식이 아닙니다");
        else if (status === 409) setAlert({ text: NO_MAIL });
        else if (status === 429) setAlert({ text: "요청이 너무 많습니다. 시간을 두고 다시 시도하세요(길면 한 시간)." });
        else setAlert({ text: "요청을 처리하지 못했습니다. 새로 고침한 뒤 다시 시도하세요" });
        lock.current = false;
        setPending(false);
      })
      .catch(() => {
        setAlert({ text: "서버에 연결하지 못했습니다" });
        lock.current = false;
        setPending(false);
      });
  });

  const error = form.formState.errors.email?.message ?? serverError;
  return (
    <>
      <h1 ref={heading} tabIndex={-1} className="mb-4 text-2xl font-semibold outline-none">비밀번호 찾기</h1>
      {site.data?.mail_available === false ? (
        <p>{NO_MAIL}</p> // 정확히 false 일 때만 막는다 — 없거나 읽기에 실패하면 폼을 그린다
      ) : (
        <>
          {alert && (
            <p ref={alertRef} tabIndex={-1} role="alert" className="mb-4 rounded-md border border-destructive p-3 text-sm text-destructive outline-none">
              {alert.text}
            </p>
          )}
          <form onSubmit={submit} noValidate className="space-y-4">
            <p>가입한 이메일 주소를 넣으면 비밀번호를 새로 정하는 링크를 보냅니다.</p>
            <div className="space-y-1">
              <Label htmlFor="email">이메일</Label>
              <Input id="email" type="email" autoComplete="username" aria-invalid={error ? true : undefined} aria-describedby={error ? "email-error" : undefined} {...form.register("email")} />
              {error && <p id="email-error" className="text-sm text-destructive">{error}</p>}
            </div>
            <Honeypot inputRef={trap} />
            <Turnstile handle={human} />
            <Button type="submit" aria-disabled={pending || undefined} className="aria-disabled:opacity-50">
              {pending ? "처리 중…" : "링크 받기"}
            </Button>
          </form>
        </>
      )}
    </>
  );
}
