import { zodResolver } from "@hookform/resolvers/zod";
import { useQueryClient } from "@tanstack/react-query";
import { useForm } from "react-hook-form";
import { z } from "zod";
import { useMe } from "@/features/auth/useMe";
import { useSite } from "@/features/home/useSite";
import { api } from "@/shared/api/client";
import type { components } from "@/shared/api/schema";
import { useSave } from "@/shared/api/useSave";
import { siteNameSchema } from "@/shared/lib/siteName";
import { useFocusOnMount } from "@/shared/lib/useFocusOnMount";
import { ConfirmButton } from "@/shared/ui/confirm";
import { Input } from "@/shared/ui/input";
import { Label } from "@/shared/ui/label";

type Site = components["schemas"]["Site"];

const settingsSchema = z.object({
  name: siteNameSchema,
  email_verification_required: z.boolean(),
  signup_method: z.enum(["link", "password"]),
  signup_closed: z.boolean(),
});

type SettingsValues = z.infer<typeof settingsSchema>;

const METHODS = [
  { value: "link", label: "메일 링크로 비밀번호 정하기", note: "가입한 사람은 메일의 링크를 열어 비밀번호를 정하면 가입이 끝납니다." },
  { value: "password", label: "가입 폼에서 비밀번호 받기", note: "가입한 사람은 메일의 링크를 열고 그 비밀번호를 넣어야 로그인할 수 있습니다." },
] as const;

/** /admin/settings — 사이트 설정(A-201). 메뉴 숨김은 편의다 — 권한이 없으면 폼 대신 안내, 막는 것은 서버다. */
export function SettingsPage() {
  const heading = useFocusOnMount<HTMLHeadingElement>();
  const me = useMe();
  const site = useSite();
  return (
    <>
      <h2 ref={heading} tabIndex={-1} className="mb-4 text-xl font-semibold outline-none">사이트 설정</h2>
      {me.isPending ? null : me.isError ? (
        // M-10: can 을 모르는 것이지 권한이 없는 것이 아니다
        <p role="alert">사이트 설정을 불러오지 못했습니다</p>
      ) : me.data?.can?.["settings.update"] !== true ? (
        <p>권한이 없습니다</p>
      ) : site.data ? (
        // 처음 값이 온 뒤에 폼을 그린다(defaultValues 는 첫 그리기 값만 쓴다). 저장 뒤 다시 읽기가 실패해도 폼은 남는다
        <SettingsForm site={site.data} />
      ) : (
        site.isError && <p role="alert">사이트 설정을 불러오지 못했습니다</p>
      )}
    </>
  );
}

/**
 * 인증·방식·가입 닫기의 처음 값은 /api/site 의 원래 값이다(signup_open 은 메일 상태가 섞인 계산값이라 쓰지 않는다). 없으면 서버 기본 — 켬·링크·받음.
 * 설명은 지금 폼 값을 저장된 값과 견줘 바뀐다(끌 때·켤 때 경고). 끄는 저장의 재인증은 서버가 물을 때만 대화상자로 열린다(ConfirmButton submit).
 */
function SettingsForm({ site }: { site: Site }) {
  const queries = useQueryClient();
  const saved = site.email_verification_required !== false;
  const form = useForm<SettingsValues>({
    resolver: zodResolver(settingsSchema),
    defaultValues: {
      name: site.name ?? "",
      email_verification_required: saved,
      signup_method: site.signup_method === "password" ? "password" : "link",
      signup_closed: site.signup_closed === true,
    },
  });
  const required = form.watch("email_verification_required");
  const method = form.watch("signup_method");
  const save = useSave({
    send: (body: SettingsValues) => api.POST("/api/admin/settings", { body }),
    success: "사이트 설정을 저장했습니다",
    onSuccess: () => queries.invalidateQueries({ queryKey: ["site"] }),
  });
  const error = form.formState.errors.name?.message ?? save.fieldErrors.name;
  const methodError = save.fieldErrors.signup_method;
  const verifyNotes = [
    required
      ? "켜면 가입한 사람은 메일로 주소를 확인해야 처음 로그인할 수 있습니다."
      : "꺼져 있으면 가입 폼에서 바로 비밀번호를 정하고, 이메일 주소가 그 사람의 것인지 확인하지 않습니다. 그동안 가입한 계정은 관리자 상세에 「이메일을 확인하지 않은 계정」으로 보입니다.",
    saved && !required && "끄면 이메일을 확인하지 않은 계정(확인을 기다리던 가입 포함)이 곧바로 로그인할 수 있습니다. 저장할 때 비밀번호를 다시 묻습니다.",
    !saved && required && "켜면 이메일을 확인하지 않은 계정은 로그아웃되고, 확인을 마칠 때까지 로그인할 수 없습니다.",
    // 경고일 뿐 저장은 막지 않는다(정확히 false 일 때만)
    required && site.mail_available === false && "메일 설정이 없어 지금은 회원가입을 받지 않습니다. 이메일을 확인하지 않은 계정은 메일을 설정할 때까지 로그인할 수 없습니다. 관리자 메뉴 「메일 설정」에서 설정하거나 이 칸을 끄세요.",
  ].filter(Boolean);
  return (
    <form onSubmit={form.handleSubmit(save.save)} noValidate className="max-w-lg space-y-4">
      <div className="space-y-1">
        <Label htmlFor="name">사이트 이름</Label>
        <Input id="name" aria-invalid={error ? true : undefined} aria-describedby={error ? "name-error" : undefined} {...form.register("name")} />
        {error && <p id="name-error" className="text-sm text-destructive">{error}</p>}
      </div>
      <div className="space-y-1">
        <div className="flex items-center gap-2">
          <input id="email_verification_required" type="checkbox" aria-describedby="verify-note" {...form.register("email_verification_required")} />
          <Label htmlFor="email_verification_required">이메일 인증 필수</Label>
        </div>
        <div id="verify-note" className="space-y-1 text-sm text-muted-foreground">
          {verifyNotes.map((note) => <p key={String(note)}>{note}</p>)}
        </div>
      </div>
      <fieldset disabled={!required} aria-describedby={required ? "method-note" : undefined} className="space-y-1">
        <legend className="text-sm font-medium">가입 방식</legend>
        {METHODS.map((m) => (
          <div key={m.value} className="flex items-center gap-2">
            {/* register 를 쓰지 않는다 — 비활성 라디오는 값을 읽지 않아 저장 값이 비어 버린다 */}
            <input id={`method-${m.value}`} type="radio" name="signup_method" value={m.value} checked={method === m.value} onChange={() => form.setValue("signup_method", m.value)} />
            <Label htmlFor={`method-${m.value}`}>{m.label}</Label>
          </div>
        ))}
        {required && <p id="method-note" className="text-sm text-muted-foreground">{METHODS.find((m) => m.value === method)?.note}</p>}
        {methodError && <p className="text-sm text-destructive">{methodError}</p>}
      </fieldset>
      <div className="space-y-1">
        <div className="flex items-center gap-2">
          <input id="signup_closed" type="checkbox" aria-describedby="closed-note" {...form.register("signup_closed")} />
          <Label htmlFor="signup_closed">회원가입 받지 않음</Label>
        </div>
        <p id="closed-note" className="text-sm text-muted-foreground">켜면 가입 화면과 머리글·로그인 화면의 「회원가입」 링크가 사라집니다. 계정은 관리자가 「새 사용자」로 만듭니다.</p>
      </div>
      <ConfirmButton submit label="저장" title="사이트 설정을 저장할까요?" description="이메일 인증을 끄려면 비밀번호를 다시 확인합니다" save={save} />
    </form>
  );
}
