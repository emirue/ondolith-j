import { zodResolver } from "@hookform/resolvers/zod";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { Fragment, useEffect, useRef, useState, type FormEvent, type InputHTMLAttributes } from "react";
import { useLocation } from "react-router";
import { useForm, type FieldPath } from "react-hook-form";
import { z } from "zod";
import { api } from "@/shared/api/client";
import { LoadError, LoadFailure } from "@/shared/api/load";
import type { components } from "@/shared/api/schema";
import { SaveAlert, useSave, type SaveFailure } from "@/shared/api/useSave";
import { useMe } from "@/features/auth/useMe";
import { Button } from "@/shared/ui/button";
import { emailSchema } from "@/shared/lib/email";
import { useFocusOnMount } from "@/shared/lib/useFocusOnMount";
import { ConfirmButton } from "@/shared/ui/confirm";
import { Input } from "@/shared/ui/input";
import { Label } from "@/shared/ui/label";

type MailView = components["schemas"]["MailView"];

const TLS_LABELS: Record<string, string> = { starttls: "STARTTLS(권장)", tls: "TLS", none: "암호화 안 함" };
const STATE_TEXT: Record<string, string> = {
  configured: "설정됨",
  missing: "설정되지 않음 — 회원가입·비밀번호 찾기 메일이 나가지 않습니다",
  unreadable: "저장된 비밀번호를 열 수 없습니다. 다시 입력하세요",
};
const CATEGORY_TEXT: Record<string, string> = {
  refused: "서버에 접속하지 못했습니다. 호스트와 포트를 확인하세요",
  timeout: "서버가 제때 답하지 않았습니다. 호스트·포트·방화벽을 확인하세요",
  tls: "보안 연결을 맺지 못했습니다. 보안 연결 방식과 포트가 맞는지 확인하세요",
  auth: "SMTP 로그인에 실패했습니다. 사용자와 비밀번호를 확인하세요",
  rejected: "메일 서버가 이 메일을 받지 않았습니다. 이 서버에서 발신 주소를 쓸 수 있는지 확인하세요",
  blocked: "이 호스트로는 보낼 수 없습니다(차단된 주소)",
  other: "원인을 알 수 없습니다",
};
const MANAGER_ONLY = "저장과 시험 발송은 「관리자」 역할만 할 수 있습니다.";

/** 발신 주소만 본다(공용 이메일 스키마, 빈 값은 서버가 정한다). 나머지 칸의 오류는 서버 422 가 칸 옆에 보인다. */
const mailSchema = z.object({
  host: z.string(),
  port: z.string(),
  tls: z.string(),
  username: z.string(),
  password: z.string(),
  from: z.string().trim().superRefine((v, ctx) => {
    const r = v === "" ? null : emailSchema.safeParse(v);
    if (r && !r.success) ctx.addIssue({ code: "custom", message: r.error.issues[0]!.message });
  }),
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
  const me = useMe();
  const view = mail.data;
  const email = me.data?.user?.email;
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
          {view.can_manage && email && <MailTest email={email} configured={view.state === "configured"} />}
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
      queries.invalidateQueries({ queryKey: ["site"] }); // mail_available 이 바뀐다 — 같은 탭의 다른 화면이 낡은 값으로 막지 않게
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

const TEST_FIELDS = ["subject", "body"] as const;
const TEST_PROGRESS = "보내는 중입니다. 서버가 답하지 않으면 시한이 지난 뒤 실패로 알려 드립니다.";

/**
 * 시험 발송 구역. 실패도 200 이라 useSave 의 성공 갈래(전역 알림)를 탈 수 없다 — 결과는 응답 본문으로 그리고,
 * 동기 잠금(useRef)·aria-disabled 는 10.5 규칙대로 여기서 지킨다. useMutation 을 쓰지 않는다.
 * 구역 status 는 처음부터 빈 채로 그린다(WCAG 4.1.3). 서버 문장·받는 주소는 보이지 않는다(분류 문구·코드만).
 */
function MailTest({ email, configured }: { email: string; configured: boolean }) {
  const { pathname, search } = useLocation();
  const lock = useRef(false);
  const fields = useRef<Record<(typeof TEST_FIELDS)[number], HTMLInputElement | HTMLTextAreaElement | null>>({ subject: null, body: null });
  const [pending, setPending] = useState(false);
  const [status, setStatus] = useState("");
  const [failure, setFailure] = useState<SaveFailure | null>(null);
  const [errors, setErrors] = useState<Record<string, string>>({});

  // 오류 칸에 aria-describedby 가 붙은 다음 초점을 옮긴다
  useEffect(() => {
    const first = TEST_FIELDS.find((name) => errors[name]);
    if (first) fields.current[first]?.focus();
  }, [errors]);

  const fail = (message: string) => setFailure({ message });
  const submit = (e: FormEvent<HTMLFormElement>) => {
    e.preventDefault();
    if (!configured || lock.current) return;
    lock.current = true;
    const form = new FormData(e.currentTarget);
    setPending(true);
    setStatus(TEST_PROGRESS);
    setFailure(null);
    setErrors({});
    api
      .POST("/api/admin/mail/test", { body: { subject: String(form.get("subject")), body: String(form.get("body")) } })
      .then(({ response, data, error }) => {
        const problem = error as { detail?: unknown; errors?: Record<string, string> } | undefined;
        setStatus("");
        if (response.ok) {
          if (data?.sent) setStatus("시험 메일을 보냈습니다. 메일함을 확인하세요.");
          else fail(`보내지 못했습니다: ${CATEGORY_TEXT[data?.category ?? ""] ?? CATEGORY_TEXT.other}${data?.code ? ` (SMTP 응답 ${data.code})` : ""}`);
        } else if (response.status === 422) {
          setErrors(problem?.errors ?? {});
        } else if (response.status === 429) {
          fail("시험 메일은 한 시간에 다섯 번까지 보낼 수 있습니다. 나중에 다시 시도하세요.");
        } else if (response.status === 401) {
          setFailure({ message: "로그인이 끝났습니다", login: `/login?next=${encodeURIComponent(pathname + search)}` });
        } else if ((response.status === 403 || response.status === 409) && typeof problem?.detail === "string") {
          fail(problem.detail);
        } else {
          fail("시험 메일을 보내지 못했습니다");
        }
      })
      .catch(() => {
        setStatus("");
        fail("서버에 연결하지 못했습니다");
      })
      .finally(() => {
        lock.current = false;
        setPending(false);
      });
  };

  const described = (name: (typeof TEST_FIELDS)[number], hint: boolean) => {
    const ids = [hint && `mail-test-${name}-hint`, errors[name] && `mail-test-${name}-error`].filter(Boolean).join(" ");
    return { "aria-invalid": errors[name] ? true : undefined, "aria-describedby": ids || undefined };
  };
  return (
    <section aria-labelledby="mail-test-title" className="space-y-4 border-t pt-4">
      <h3 id="mail-test-title" className="text-lg font-semibold">시험 메일 보내기</h3>
      <p className="text-sm text-muted-foreground">로그인한 관리자의 주소({email})로만 보냅니다. 한 시간에 다섯 번까지 보낼 수 있습니다. 저장한 설정으로 보냅니다.</p>
      <form onSubmit={submit} noValidate className="space-y-4">
        <div className="space-y-1">
          <Label htmlFor="mail-test-subject">제목</Label>
          <Input id="mail-test-subject" name="subject" autoComplete="off" ref={(el) => void (fields.current.subject = el)} {...described("subject", true)} />
          <p id="mail-test-subject-hint" className="text-sm text-muted-foreground">비우면 「메일 설정 시험」</p>
          {errors.subject && <p id="mail-test-subject-error" className="text-sm text-destructive">{errors.subject}</p>}
        </div>
        <div className="space-y-1">
          <Label htmlFor="mail-test-body">내용</Label>
          <textarea
            id="mail-test-body"
            name="body"
            rows={4}
            autoComplete="off"
            ref={(el) => void (fields.current.body = el)}
            className="w-full min-w-0 rounded-lg border border-input bg-transparent px-2.5 py-1 text-base outline-none focus-visible:border-ring focus-visible:ring-3 focus-visible:ring-ring/50 aria-invalid:border-destructive aria-invalid:ring-3 aria-invalid:ring-destructive/20 md:text-sm dark:bg-input/30"
            {...described("body", false)}
          />
          {errors.body && <p id="mail-test-body-error" className="text-sm text-destructive">{errors.body}</p>}
        </div>
        {configured ? (
          <Button type="submit" aria-disabled={pending || undefined}>{pending ? "보내는 중…" : "시험 메일 보내기"}</Button>
        ) : (
          <p>설정을 저장한 뒤 시험할 수 있습니다.</p>
        )}
        <p role="status" className="text-sm">{status}</p>
      </form>
      <SaveAlert failure={failure} />
    </section>
  );
}
