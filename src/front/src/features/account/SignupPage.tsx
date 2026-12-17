import { zodResolver } from "@hookform/resolvers/zod";
import { useQuery } from "@tanstack/react-query";
import { useEffect, useRef, useState } from "react";
import { useForm } from "react-hook-form";
import { Link } from "react-router";
import { z } from "zod";
import { useSite } from "@/features/home/useSite";
import { api } from "@/shared/api/client";
import { customFieldsSchema, errorSlot, initialValues, slot, toPayload, type FieldDef, type FieldValue } from "@/shared/lib/customFields";
import { emailSchema } from "@/shared/lib/email";
import { passwordSchema } from "@/shared/lib/password";
import { DISPLAY_NAME_MAX, nameSchema } from "@/shared/lib/siteName";
import { useFocusOnMount } from "@/shared/lib/useFocusOnMount";
import { Button } from "@/shared/ui/button";
import { CustomFieldsForm } from "@/shared/ui/CustomFieldsForm";
import { Honeypot, trapped } from "@/shared/ui/Honeypot";
import { Turnstile, verified, type Human } from "@/shared/ui/Turnstile";
import { Input } from "@/shared/ui/input";
import { Label } from "@/shared/ui/label";

const linkSchema = z.object({ email: emailSchema, display_name: nameSchema(DISPLAY_NAME_MAX) });
type Values = { email: string; display_name: string; password?: string; password_confirm?: string; cf: Record<string, FieldValue> };
type Name = Exclude<keyof Values, "cf">;

const GENERIC = "요청을 처리하지 못했습니다. 새로 고침한 뒤 다시 시도하세요";
const CLOSED = "지금은 회원가입을 받지 않습니다. 계정이 필요하면 사이트 관리자에게 문의하세요.";
const RACE = "사이트 설정이 바뀌었습니다. 새로 고침한 뒤 다시 가입하세요.";
const FIELDS_CHANGED = "회원 항목이 바뀌었습니다. 새로 고침하세요";
const NOTES = {
  link: "가입하면 넣은 주소로 메일을 보냅니다. 메일의 링크를 열어 비밀번호를 정하면 가입이 끝납니다.",
  password: "가입하면 넣은 주소로 확인 메일을 보냅니다. 메일의 링크를 열고 이 비밀번호를 넣어야 로그인할 수 있습니다.",
};

/**
 * /signup — 회원가입(P-103, 1-E 스펙 7.9). useSave 를 쓰지 않는다: 결과가 같은 주소의 새 h1 이라 성공 알림을 또 띄우지 않는다.
 * 동기 잠금·일반 함수 POST 는 여기서 직접 지킨다(시간당 버킷을 태우므로 두 번 보내지 않는다, 10.5).
 * 모양과 결과 갈래는 /api/site 의 칸으로 정한다 — 값을 모르면 칸 넷·결과 마지막 갈래(모든 설정에 참인 문장).
 * 결과는 어느 주소(새·중복)에나 같다. 켬 갈래만 입력한 주소를 되비춘다(오타를 알아채게).
 */
export function SignupPage() {
  const site = useSite();
  const [sent, setSent] = useState<string | null>(null);
  const s = site.data;
  return (
    <main className="mx-auto max-w-sm p-6">
      {sent !== null ? (
        <Sent address={sent} required={s?.email_verification_required} method={s?.signup_method} mail={s?.mail_available} />
      ) : (
        <Ask settled={!site.isPending} open={s?.signup_open} required={s?.email_verification_required} method={s?.signup_method} onSent={setSent} />
      )}
    </main>
  );
}

function Sent({ address, required, method, mail }: { address: string; required?: boolean; method?: string; mail?: boolean }) {
  const heading = useFocusOnMount<HTMLHeadingElement>();
  const asked = required === true && (method === "link" || method === "password");
  const title = asked ? "메일을 확인하세요" : "가입 신청을 받았습니다";
  return (
    <>
      <h1 ref={heading} tabIndex={-1} className="mb-4 text-2xl font-semibold outline-none">{title}</h1>
      {asked ? (
        <>
          <p className="mb-2">
            {address} 로 안내 메일을 보냅니다. 메일에 적힌 다음 단계를 따르세요.{" "}
            {method === "link"
              ? "비밀번호를 정하는 링크는 30분 동안 쓸 수 있고, 시간이 지났으면 비밀번호 찾기에서 새 링크를 받을 수 있습니다. 메일이 오지 않으면 스팸함을 확인하세요."
              : "메일이 오지 않으면 스팸함을 확인하세요. 로그인을 시도하면 확인 메일을 다시 보냅니다."}
          </p>
          {method === "link" ? <Link to="/password/reset" className="underline">비밀번호 찾기</Link> : <Link to="/login" className="underline">로그인</Link>}
        </>
      ) : required === false ? (
        <>
          <p><Link to="/login" className="underline">로그인하세요</Link>.</p>
          {mail === true && <p>이미 가입된 주소라면 그 주소로 안내 메일을 보냅니다.</p>}
        </>
      ) : (
        <>
          <p className="mb-2">비밀번호를 정하라는 메일이 왔다면 그 링크로 비밀번호를 정한 뒤 로그인하세요. 확인 메일이 왔다면 그 링크로 확인한 뒤 로그인하세요. 그런 메일이 없으면 넣은 비밀번호로 로그인하세요.</p>
          <Link to="/login" className="underline">로그인</Link>
        </>
      )}
    </>
  );
}

function Ask({ settled, open, required, method, onSent }: { settled: boolean; open?: boolean; required?: boolean; method?: string; onSent: (address: string) => void }) {
  const heading = useFocusOnMount<HTMLHeadingElement>();
  // 회원 항목 정의(공개, 요청자와 무관 — ["me"] 밖). 읽기에 실패하면 항목 없이 그린다 — 서버가 막는다
  const fields = useQuery({
    queryKey: ["user-fields"],
    queryFn: async () => {
      const { data, response } = await api.GET("/api/user-fields");
      if (!response.ok || !data) throw new Error(`user-fields ${response.status}`);
      return data;
    },
  });
  return (
    <>
      <h1 ref={heading} tabIndex={-1} className="mb-4 text-2xl font-semibold outline-none">회원가입</h1>
      {!settled || fields.isPending ? null : open === false ? (
        <p>{CLOSED}</p> // 정확히 false 일 때만 막는다 — 없거나 읽기에 실패하면 폼을 그리고 서버가 막는다
      ) : (
        // 폼이 열린 사이 /api/site 를 다시 읽어 링크 모양이 바뀌면 새로 연다 — 칸과 검사(스키마 사본)가 함께 바뀌게
        <SignupForm key={String(required === true && method === "link")} defs={fields.data?.items ?? []} required={required} method={method} onSent={onSent} />
      )}
    </>
  );
}

/** 사이트 설정과 회원 항목 정의가 모두 온 뒤 마운트한다 — 정의는 폼을 연 때의 사본이다(순번 이름과 값이 어긋나지 않게, 2-C 해석 10). */
function SignupForm({ defs, required, method, onSent }: { defs: FieldDef[]; required?: boolean; method?: string; onSent: (address: string) => void }) {
  const alertRef = useRef<HTMLParagraphElement>(null);
  const lock = useRef(false);
  const trap = useRef<HTMLInputElement>(null);
  const human = useRef<Human>(null);
  const [pending, setPending] = useState(false);
  // 같은 문구가 다시 와도 초점을 다시 받게 새 객체로 둔다
  const [alert, setAlert] = useState<{ text: string } | null>(null);
  const [serverErrors, setServerErrors] = useState<Record<string, string>>({});
  // 링크 모양만 비밀번호 칸이 없다. 값을 모르면(방식 칸만 없을 때 포함) 칸을 그린다 — 서버가 링크 갈래면 읽지 않는다
  const linkShape = required === true && method === "link";
  const note = required === true && (method === "link" || method === "password") ? NOTES[method] : null;
  const [cf] = useState(() => {
    // refine 뒤에는 extend 할 수 없어 회원 항목(cf)을 먼저 붙인다. 확인 칸은 프런트만 본다 — 요청 본문에 싣지 않는다
    const withFields = linkSchema.extend({ cf: customFieldsSchema(defs) });
    const schema = linkShape ? withFields : withFields
      .extend({ password: passwordSchema, password_confirm: z.string() })
      .refine((v) => v.password === v.password_confirm, { path: ["password_confirm"], message: "비밀번호 확인이 다릅니다" });
    return { defs, initial: initialValues(defs), schema };
  });
  const form = useForm<Values>({ resolver: zodResolver(cf.schema), defaultValues: { email: "", display_name: "", password: "", password_confirm: "", cf: cf.initial } });

  useEffect(() => {
    if (alert) alertRef.current?.focus();
  }, [alert]);
  // 그린 뒤에 옮긴다 — 칸에 aria-describedby 가 붙은 다음이라야 오류를 읽는다
  useEffect(() => {
    const first = (["email", "display_name", "password"] as const).find((name) => serverErrors[name]);
    if (first) return form.setFocus(first);
    // 회원 항목 오류는 그 칸으로, 칸 하나를 가리키지 않거나 짝이 없으면 머리 줄로
    const field = Object.keys(serverErrors).find((k) => k === "custom_fields" || k.startsWith("custom_fields."));
    if (field === undefined) return;
    const i = errorSlot(cf.defs, field);
    if (i === null) document.getElementById("cf-error")?.focus();
    else form.setFocus(`cf.${slot(i)}`);
  }, [serverErrors, form]);

  const fail = (text: string) => {
    setAlert({ text });
    lock.current = false;
    setPending(false);
  };

  const submit = form.handleSubmit(({ email, display_name, password, cf: values }) => {
    if (lock.current) return;
    lock.current = true;
    setPending(true);
    setAlert(null);
    setServerErrors({});
    // 고른 항목이 없으면 칸 자체를 보내지 않는다(2-C 해석 1 — 정의가 없을 때의 본문이 그대로다)
    const fields = toPayload(cf.defs, values, cf.initial);
    const custom = Object.keys(fields).length ? { custom_fields: fields } : {};
    api
      .POST("/api/account/signup", { body: linkShape ? { email, display_name, ...custom, ...trapped(trap), ...verified(human) } : { email, display_name, password, ...custom, ...trapped(trap), ...verified(human) } })
      .finally(() => human.current?.reset())
      .then(({ response, error }) => {
        const status = response.status;
        const problem = error as { detail?: unknown; errors?: Record<string, string> } | undefined;
        if (status === 204) return onSent(email);
        if (status === 422) {
          const errors = problem?.errors ?? {};
          if (errors.password && linkShape) return fail(RACE);
          // 칸 없는 422 는 자동 입력 방지 확인 실패다(6-G) — 서버 문구
          if (Object.keys(errors).length === 0) return fail(typeof problem?.detail === "string" ? problem.detail : GENERIC);
          setServerErrors(errors);
          lock.current = false;
          setPending(false);
        } else if (status === 429) fail("요청이 너무 많습니다. 시간을 두고 다시 시도하세요(길면 한 시간).");
        else if ((status === 403 || status === 502) && typeof problem?.detail === "string") fail(problem.detail);
        else fail(GENERIC);
      })
      .catch(() => fail("서버에 연결하지 못했습니다"));
  });

  const field = (name: Name, label: string, props: { type?: string; autoComplete: string; hint?: string }) => {
    const error = form.formState.errors[name]?.message ?? serverErrors[name];
    const described = [props.hint && `${name}-hint`, error && `${name}-error`].filter(Boolean).join(" ") || undefined;
    return (
      <div className="space-y-1">
        <Label htmlFor={name}>{label}</Label>
        <Input id={name} type={props.type} autoComplete={props.autoComplete} aria-invalid={error ? true : undefined} aria-describedby={described} {...form.register(name)} />
        {props.hint && <p id={`${name}-hint`} className="text-sm text-muted-foreground">{props.hint}</p>}
        {error && <p id={`${name}-error`} className="text-sm text-destructive">{error}</p>}
      </div>
    );
  };

  return (
    <>
      {alert && (
        <p ref={alertRef} tabIndex={-1} role="alert" className="mb-4 rounded-md border border-destructive p-3 text-sm text-destructive outline-none">
          {alert.text}
        </p>
      )}
      <form onSubmit={submit} noValidate className="space-y-4">
        {note && <p>{note}</p>}
        {field("email", "이메일", { type: "email", autoComplete: "username" })}
        {field("display_name", "표시 이름", { autoComplete: "nickname", hint: `${DISPLAY_NAME_MAX}자 이하` })}
        {!linkShape && field("password", "비밀번호", { type: "password", autoComplete: "new-password", hint: "10자 이상, 72바이트 이하(한글은 약 24자)" })}
        {!linkShape && field("password_confirm", "비밀번호 확인", { type: "password", autoComplete: "new-password" })}
        <CustomFieldsForm defs={cf.defs} form={form} errors={serverErrors} changed={FIELDS_CHANGED} />
        <Honeypot inputRef={trap} />
        <Turnstile handle={human} />
        <Button type="submit" aria-disabled={pending || undefined} className="aria-disabled:opacity-50">
          {pending ? "처리 중…" : "가입"}
        </Button>
      </form>
      <p className="mt-4 text-sm">이미 계정이 있나요? <Link to="/login" className="underline">로그인</Link></p>
    </>
  );
}
