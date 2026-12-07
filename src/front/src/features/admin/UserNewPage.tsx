import { zodResolver } from "@hookform/resolvers/zod";
import { useQueryClient } from "@tanstack/react-query";
import type { InputHTMLAttributes } from "react";
import { useForm, type FieldPath } from "react-hook-form";
import { useNavigate } from "react-router";
import { z } from "zod";
import { useSite } from "@/features/home/useSite";
import { api } from "@/shared/api/client";
import type { components } from "@/shared/api/schema";
import { SaveAlert, useSave } from "@/shared/api/useSave";
import { emailSchema } from "@/shared/lib/email";
import { DISPLAY_NAME_MAX, nameSchema } from "@/shared/lib/siteName";
import { useFocusOnMount } from "@/shared/lib/useFocusOnMount";
import { Button } from "@/shared/ui/button";
import { Input } from "@/shared/ui/input";
import { Label } from "@/shared/ui/label";

/** 서버(UsersController.CreateUser)와 같은 규칙. 비밀번호는 관리자가 정하지 않는다 — 주인이 메일의 링크로 정한다(1-E2). */
const newUserSchema = z.object({ email: emailSchema, display_name: nameSchema(DISPLAY_NAME_MAX) });

type NewUserValues = z.infer<typeof newUserSchema>;

/** /admin/users/new — 새 사용자(A-402 생성). 성공하면 상세로 가고, 알림은 상세 주소에서 보인다. */
export function UserNewPage() {
  const heading = useFocusOnMount<HTMLHeadingElement>();
  const navigate = useNavigate();
  const queries = useQueryClient();
  const site = useSite();
  const form = useForm<NewUserValues>({
    resolver: zodResolver(newUserSchema),
    defaultValues: { email: "", display_name: "" },
  });
  const save = useSave<NewUserValues, components["schemas"]["Created"]>({
    send: (body) => api.POST("/api/admin/users", { body }),
    success: "사용자를 만들었습니다. 비밀번호를 정하는 메일을 그 주소로 보냅니다.",
    noticePath: (d) => `/admin/users/${d?.id}`,
    onSuccess: (d) => {
      queries.invalidateQueries({ queryKey: ["admin", "users"] });
      navigate(`/admin/users/${d?.id}`);
    },
    focus: (field) => form.setFocus(field as FieldPath<NewUserValues>),
  });
  const errors = form.formState.errors;
  const field = (name: FieldPath<NewUserValues>, label: string, props: InputHTMLAttributes<HTMLInputElement> = {}) => {
    const error = errors[name]?.message ?? save.fieldErrors[name];
    return (
      <div className="space-y-1">
        <Label htmlFor={name}>{label}</Label>
        <Input id={name} aria-invalid={error ? true : undefined} aria-describedby={error ? `${name}-error` : undefined} {...props} {...form.register(name)} />
        {error && <p id={`${name}-error`} className="text-sm text-destructive">{error}</p>}
      </div>
    );
  };
  return (
    <>
      <h2 ref={heading} tabIndex={-1} className="mb-4 text-xl font-semibold outline-none">새 사용자</h2>
      {site.data?.mail_available === false ? (
        <p>메일 설정이 없어 계정을 만들 수 없습니다. 관리자 메뉴 「메일 설정」에서 먼저 설정하세요. 또는 「사이트 설정」에서 회원가입을 받으면서 이메일 인증을 끄면 가입으로 계정을 받을 수 있습니다.</p> // 정확히 false 일 때만 막는다 — 서버 409 가 다시 막는다
      ) : (
        <form onSubmit={form.handleSubmit(save.save)} noValidate className="max-w-lg space-y-4">
          <p>계정을 만들면 그 주소로 비밀번호를 정하는 메일을 보냅니다. 링크는 30분 동안 쓸 수 있습니다. 관리자는 비밀번호를 정하지 않습니다.</p>
          <SaveAlert failure={save.failure} />
          {field("email", "이메일", { type: "email", autoComplete: "off" })}
          {field("display_name", "표시 이름", { autoComplete: "off" })}
          <Button type="submit" aria-disabled={save.pending || undefined} className="aria-disabled:opacity-50">
            {save.pending ? "처리 중…" : "만들기"}
          </Button>
        </form>
      )}
    </>
  );
}
