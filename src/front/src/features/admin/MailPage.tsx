import { zodResolver } from "@hookform/resolvers/zod";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { Fragment, type InputHTMLAttributes } from "react";
import { useForm, type FieldPath } from "react-hook-form";
import { z } from "zod";
import { api } from "@/shared/api/client";
import { LoadError, LoadFailure } from "@/shared/api/load";
import type { components } from "@/shared/api/schema";
import { useSave } from "@/shared/api/useSave";
import { useFocusOnMount } from "@/shared/lib/useFocusOnMount";
import { ConfirmButton } from "@/shared/ui/confirm";
import { Input } from "@/shared/ui/input";
import { Label } from "@/shared/ui/label";

type MailView = components["schemas"]["MailView"];

const TLS_LABELS: Record<string, string> = { starttls: "STARTTLS(권장)", tls: "TLS", none: "암호화 안 함" };
const STATE_TEXT: Record<string, string> = {
  configured: "설정됨",
  missing: "설정되지 않음 — 메일이 나가지 않습니다",
  unreadable: "저장된 비밀번호를 열 수 없습니다. 다시 입력하세요",
};
const MANAGER_ONLY = "저장과 시험 발송은 「관리자」 역할만 할 수 있습니다.";

/** 발신 주소만 본다(서버: strip → 형식 → 254자). 빈 값은 서버가 정한다. 나머지 칸의 오류는 서버 422 가 칸 옆에 보인다. */
const email = z.email();
const mailSchema = z.object({
  host: z.string(),
  port: z.string(),
  tls: z.string(),
  username: z.string(),
  password: z.string(),
  from: z
    .string()
    .refine((v) => v.trim() === "" || email.safeParse(v.trim()).success, "이메일 형식이 아닙니다")
    .refine((v) => v.trim().length <= 254, "254자 이하"),
  from_name: z.string(),
});

type MailValues = z.infer<typeof mailSchema>;

/** /admin/mail — 메일 설정(A-205). 저장·시험 발송은 superuser 만(can_manage), 메뉴는 settings.update 면 보인다. */
export function MailPage() {
  const heading = useFocusOnMount<HTMLHeadingElement>();
  const mail = useQuery({
    queryKey: ["admin", "mail"],
    // 떠나면 지운다 — 로그아웃 뒤 같은 탭의 다른 계정에게 앞 값이 응답 전에 보이지 않게
    gcTime: 0,
    queryFn: async () => {
      const { data, response } = await api.GET("/api/admin/mail");
      if (!response.ok || !data) throw new LoadError(response.status);
      return data;
    },
  });
  const view = mail.data;
  return (
    <>
      <h2 ref={heading} tabIndex={-1} className="mb-4 text-xl font-semibold outline-none">메일 설정</h2>
      {mail.isError && <LoadFailure error={mail.error} failed="메일 설정을 불러오지 못했습니다" />}
      {view && (
        <div className="max-w-lg space-y-4">
          <div className="space-y-1">
            <span className="block text-sm font-medium">메일 링크 기준 주소</span>
            <p className="[overflow-wrap:anywhere]">{view.base_url}</p>
            <p className="text-sm text-muted-foreground">메일의 링크는 이 주소로 시작합니다. 바꾸려면 서버의 설정 파일(site.url)을 고치고 다시 시작하세요.</p>
          </div>
          <p id="mail-state">{STATE_TEXT[view.state ?? ""]}</p>
          {view.can_manage ? <MailForm view={view} /> : <MailReadOnly view={view} />}
        </div>
      )}
    </>
  );
}

function MailReadOnly({ view }: { view: MailView }) {
  const rows: [string, string][] = [
    ["SMTP 호스트", view.host || "없음"],
    ["포트", view.port == null ? "없음" : String(view.port)],
    ["보안 연결", TLS_LABELS[view.tls ?? ""] ?? "없음"],
    ["SMTP 사용자", view.username || "없음"],
    ["SMTP 비밀번호", view.password_set ? "설정됨" : "설정되지 않음"],
    ["발신 주소", view.from || "없음"],
    ["발신 이름", view.from_name || "없음"],
  ];
  return (
    <>
      <dl aria-label="저장된 값" className="grid grid-cols-[auto_minmax(0,1fr)] gap-x-4 gap-y-1">
        {rows.map(([name, value]) => (
          <Fragment key={name}>
            <dt className="font-medium">{name}</dt>
            <dd className="[overflow-wrap:anywhere]">{value}</dd>
          </Fragment>
        ))}
      </dl>
      <p>{MANAGER_ONLY}</p>
    </>
  );
}

/** 데이터가 온 뒤에 마운트한다 — defaultValues 는 첫 그리기 값만 쓴다. 비밀번호 칸은 GET 값으로 채우지 않는다(항상 빈 값). */
function MailForm({ view }: { view: MailView }) {
  const queries = useQueryClient();
  const form = useForm<MailValues>({
    resolver: zodResolver(mailSchema),
    defaultValues: {
      host: view.host ?? "",
      port: view.port == null ? "" : String(view.port),
      tls: view.tls ?? "starttls",
      username: view.username ?? "",
      password: "",
      from: view.from ?? "",
      from_name: view.from_name ?? "",
    },
  });
  // useSave 는 useMutation 을 쓰지 않는다 — 비밀번호가 변경 캐시에 남지 않는다
  const save = useSave<MailValues>({
    send: (v) => api.POST("/api/admin/mail", { body: { ...v, port: v.port === "" ? null : Number(v.port) } }),
    success: "메일 설정을 저장했습니다",
    offline: "서버에 연결하지 못했습니다",
    onSuccess: () => {
      form.setValue("password", ""); // 저장된 비밀번호는 칸에 남기지 않는다
      queries.invalidateQueries({ queryKey: ["admin", "mail"] });
    },
    focus: (name) => form.setFocus(name as FieldPath<MailValues>),
  });
  const described = (name: FieldPath<MailValues>, hint: boolean, extra?: string) => {
    const error = form.formState.errors[name]?.message ?? save.fieldErrors[name];
    const ids = [hint && `${name}-hint`, extra, error && `${name}-error`].filter(Boolean).join(" ");
    return { error, props: { "aria-invalid": error ? true : undefined, "aria-describedby": ids || undefined } };
  };
  const field = (name: FieldPath<MailValues>, label: string, o: { hint?: string; extra?: string } & InputHTMLAttributes<HTMLInputElement> = {}) => {
    const { hint, extra, ...input } = o;
    const { error, props } = described(name, !!hint, extra);
    return (
      <div className="space-y-1">
        <Label htmlFor={name}>{label}</Label>
        <Input id={name} autoComplete="off" {...props} {...input} {...form.register(name)} />
        {hint && <p id={`${name}-hint`} className="text-sm text-muted-foreground">{hint}</p>}
        {error && <p id={`${name}-error`} className="text-sm text-destructive">{error}</p>}
      </div>
    );
  };
  const tls = described("tls", true);
  return (
    <form onSubmit={form.handleSubmit(save.save)} noValidate className="space-y-4">
      {field("host", "SMTP 호스트")}
      {field("port", "포트", { type: "number", hint: "STARTTLS 는 보통 587, TLS 는 465" })}
      <div className="space-y-1">
        <Label htmlFor="tls">보안 연결</Label>
        <select id="tls" autoComplete="off" className="h-8 w-full rounded-lg border border-input bg-transparent px-2.5 text-base md:text-sm" {...tls.props} {...form.register("tls")}>
          {Object.entries(TLS_LABELS).map(([value, name]) => <option key={value} value={value}>{name}</option>)}
        </select>
        <p id="tls-hint" className="text-sm text-muted-foreground">암호화 안 함은 같은 서버 안의 릴레이에만 쓰세요. SMTP 비밀번호와 메일의 링크가 평문으로 갑니다.</p>
        {tls.error && <p id="tls-error" className="text-sm text-destructive">{tls.error}</p>}
      </div>
      {field("username", "SMTP 사용자", { hint: "인증 없는 릴레이면 비워 두세요. 비우고 저장하면 저장된 비밀번호도 지웁니다." })}
      {field("password", "SMTP 비밀번호", {
        type: "password",
        autoComplete: "new-password",
        hint: "비워 두면 저장된 비밀번호를 그대로 둡니다. 호스트·포트·보안 연결·사용자를 바꾸면 다시 넣어야 합니다. 저장된 비밀번호는 다시 보이지 않습니다.",
        extra: view.state === "unreadable" ? "mail-state" : undefined,
      })}
      {field("from", "발신 주소", { type: "email" })}
      {field("from_name", "발신 이름")}
      <ConfirmButton submit label="저장" title="메일 설정을 저장할까요?" description="관리자 비밀번호를 다시 확인한 뒤 저장합니다" save={save} />
    </form>
  );
}
