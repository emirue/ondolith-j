import { zodResolver } from "@hookform/resolvers/zod";
import { useQueryClient } from "@tanstack/react-query";
import { useEffect, useRef, useState } from "react";
import { useForm } from "react-hook-form";
import { Link, useNavigate, useSearchParams } from "react-router";
import { z } from "zod";
import { useSite } from "@/features/home/useSite";
import { api } from "@/shared/api/client";
import { useFocusOnMount } from "@/shared/lib/useFocusOnMount";
import { Button } from "@/shared/ui/button";
import { Input } from "@/shared/ui/input";
import { Label } from "@/shared/ui/label";
import { safeNext } from "./safeNext";

const loginSchema = z.object({
  email: z.string().trim().min(1, "필수입니다").max(254, "254자 이하"),
  password: z.string().min(1, "필수입니다").max(1000, "1000자 이하"),
  remember: z.boolean(),
});

type LoginValues = z.infer<typeof loginSchema>;

/**
 * 로그인 화면(P-101). 실패 사유는 서버 문구 그대로 — 서버가 계정 존재를 구분하지 않는다(FR-201).
 * 아이디 저장(FR-218): 서버가 로그인 성공 때 쓴 HttpOnly 쿠키의 이메일을 GET /api/auth/remembered 로 받아 빈 이메일 칸만 채운다. 끄고 로그인하면 칸을 싣지 않아 서버가 지운다.
 */
export function LoginPage() {
  const heading = useFocusOnMount<HTMLHeadingElement>();
  const alertRef = useRef<HTMLParagraphElement>(null);
  const [error, setError] = useState<string | null>(null);
  const [params] = useSearchParams();
  const navigate = useNavigate();
  const queries = useQueryClient();
  const signupOpen = useSite().data?.signup_open === true; // 링크는 정확히 true 일 때만 — 값을 모르면 늘 실패할 수 있는 링크를 내놓지 않는다
  const form = useForm<LoginValues>({ resolver: zodResolver(loginSchema), defaultValues: { email: "", password: "", remember: false } });
  const { register, formState: { errors, isSubmitting } } = form;

  // 손댄 쿠키는 서버가 null 로 돌려준다. 늦게 와도 이미 쓴 이메일은 덮지 않는다. 실패는 조용히 — 칸이 비어 있을 뿐이다
  useEffect(() => {
    api.GET("/api/auth/remembered").then(({ data }) => {
      if (!data?.email || form.getValues("email") !== "") return;
      form.setValue("email", data.email);
      form.setValue("remember", true);
    }, () => {});
  }, [form]);

  // 오류가 뜨면 알림으로 포커스를 옮겨 키보드·스크린 리더 사용자도 알게 한다
  useEffect(() => {
    if (error) alertRef.current?.focus();
  }, [error]);

  const onSubmit = form.handleSubmit(async ({ remember, ...values }) => {
    setError(null);
    try {
      const { response, error: problem } = await api.POST("/api/auth/login", { body: remember ? { ...values, remember } : values });
      if (response.status === 204) {
        queries.removeQueries({ queryKey: ["me"] });
        queries.removeQueries({ queryKey: ["admin"] });
        queries.removeQueries({ queryKey: ["boards"] }); // 게시판·글은 요청자마다 다르다(BQ2) — 앞 사람이 본 비공개 게시판·비밀글 제목이 남지 않게
        queries.removeQueries({ queryKey: ["shop"] }); // 쇼핑몰 장바구니는 요청자마다 다르다 — 로그인 뒤 병합된 장바구니를 다시 읽는다(3-B 5.1)
        queries.resetQueries({ queryKey: ["menus"] }); // 공개 메뉴는 요청자마다 다르다(BQ7) — 떠 있는 메뉴도 다시 읽는다
        navigate(safeNext(params.get("next")), { replace: true });
        return;
      }
      if (response.status === 429) return setError("잠시 뒤 다시 시도하세요");
      setError(problem?.detail ?? `로그인하지 못했습니다(${response.status})`);
    } catch {
      setError("서버에 연결하지 못했습니다");
    }
  });

  return (
    <main className="mx-auto max-w-sm p-6">
      <h1 ref={heading} tabIndex={-1} className="mb-4 text-2xl font-semibold outline-none">로그인</h1>
      {error && (
        <p ref={alertRef} tabIndex={-1} role="alert" className="mb-4 rounded-md border border-destructive p-3 text-sm text-destructive">
          {error}
        </p>
      )}
      <form onSubmit={onSubmit} noValidate className="space-y-4">
        {(["email", "password"] as const).map((name) => (
          <div key={name} className="space-y-1">
            <Label htmlFor={name}>{name === "email" ? "이메일" : "비밀번호"}</Label>
            <Input id={name} type={name === "email" ? "email" : "password"}
              autoComplete={name === "email" ? "username" : "current-password"}
              aria-invalid={errors[name] ? true : undefined} aria-describedby={errors[name] ? `${name}-error` : undefined}
              {...register(name)} />
            {errors[name] && <p id={`${name}-error`} className="text-sm text-destructive">{errors[name]?.message}</p>}
          </div>
        ))}
        <div className="flex items-center gap-2">
          <input id="remember" type="checkbox" {...register("remember")} />
          <Label htmlFor="remember">아이디 저장</Label>
        </div>
        <Button type="submit" disabled={isSubmitting}>로그인</Button>
      </form>
      <p className="mt-4 text-sm">
        {signupOpen && <><Link to="/signup" className="underline">회원가입</Link> · </>}
        <Link to="/password/reset" className="underline">비밀번호 찾기</Link>
      </p>
    </main>
  );
}
