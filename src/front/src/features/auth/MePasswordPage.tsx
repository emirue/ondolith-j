import { zodResolver } from "@hookform/resolvers/zod";
import { useForm } from "react-hook-form";
import { Navigate, useNavigate } from "react-router";
import { z } from "zod";
import { api } from "@/shared/api/client";
import { SaveAlert, useSave } from "@/shared/api/useSave";
import { passwordSchema } from "@/shared/lib/password";
import { useFocusOnMount } from "@/shared/lib/useFocusOnMount";
import { Button } from "@/shared/ui/button";
import { Input } from "@/shared/ui/input";
import { Label } from "@/shared/ui/label";
import { useMe } from "./useMe";

// 서버(MeController P-109)와 같은 규칙. 확인 칸은 프런트만 본다 — 요청 본문에 싣지 않는다
const passwordChangeSchema = z
  .object({
    current_password: z.string().min(1, "필수입니다").max(1000, "1000자 이하"),
    new_password: passwordSchema,
    new_password_confirm: z.string(),
  })
  .refine((v) => v.new_password === v.new_password_confirm, { path: ["new_password_confirm"], message: "비밀번호 확인이 다릅니다" });

type Values = z.infer<typeof passwordChangeSchema>;

const FIELDS = [
  { name: "current_password", label: "현재 비밀번호", autoComplete: "current-password" },
  { name: "new_password", label: "새 비밀번호", autoComplete: "new-password" },
  { name: "new_password_confirm", label: "새 비밀번호 확인", autoComplete: "new-password" },
] as const;

const NEW_HINT = "10자 이상, 72바이트 이하(한글은 약 24자). 바꾸면 다른 기기의 로그인은 모두 끊기고 이 기기는 그대로입니다.";

/** /me/password — 비밀번호 변경(P-109). 로그인 전은 /api/me 의 user 가 null 이다(익명에도 200). 막는 것은 서버다. */
export function MePasswordPage() {
  const heading = useFocusOnMount<HTMLHeadingElement>();
  const me = useMe();
  const user = me.data?.user;
  return (
    <main className="mx-auto max-w-lg p-6">
      <h1 ref={heading} tabIndex={-1} className="mb-4 text-2xl font-semibold outline-none">비밀번호 변경</h1>
      {me.isError && <p role="alert">내 정보를 불러오지 못했습니다</p>}
      {me.data && !user && <Navigate to="/login?next=%2Fme%2Fpassword" replace />}
      {user && <PasswordForm email={user.email ?? ""} />}
    </main>
  );
}

function PasswordForm({ email }: { email: string }) {
  const navigate = useNavigate();
  const form = useForm<Values>({
    resolver: zodResolver(passwordChangeSchema),
    defaultValues: { current_password: "", new_password: "", new_password_confirm: "" },
  });
  const save = useSave({
    send: ({ new_password_confirm: _, ...body }: Values) => api.POST("/api/me/password", { body }),
    success: "비밀번호를 바꿨습니다. 다른 기기의 로그인은 모두 끊겼습니다.",
    offline: "서버에 연결하지 못했습니다",
    noticePath: () => "/me",
    onSuccess: () => navigate("/me"),
    focus: (field) => form.setFocus(field as keyof Values),
  });
  return (
    <>
      <SaveAlert failure={save.failure} focus />
      <form onSubmit={form.handleSubmit(save.save)} noValidate className="space-y-4">
        <div className="space-y-1">
          <Label htmlFor="account">계정</Label>
          <Input id="account" readOnly value={email} autoComplete="username" />
        </div>
        {FIELDS.map(({ name, label, autoComplete }) => {
          const error = form.formState.errors[name]?.message ?? save.fieldErrors[name];
          const hint = name === "new_password" ? `${name}-hint` : null;
          const described = [hint, error ? `${name}-error` : null].filter(Boolean).join(" ") || undefined;
          return (
            <div key={name} className="space-y-1">
              <Label htmlFor={name}>{label}</Label>
              <Input id={name} type="password" autoComplete={autoComplete} aria-invalid={error ? true : undefined}
                aria-describedby={described} {...form.register(name)} />
              {hint && <p id={hint} className="text-sm text-muted-foreground">{NEW_HINT}</p>}
              {error && <p id={`${name}-error`} className="text-sm text-destructive">{error}</p>}
            </div>
          );
        })}
        <Button type="submit" aria-disabled={save.pending || undefined} className="aria-disabled:opacity-50">
          {save.pending ? "처리 중…" : "비밀번호 바꾸기"}
        </Button>
      </form>
    </>
  );
}
