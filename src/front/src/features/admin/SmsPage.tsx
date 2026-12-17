import { useQuery, useQueryClient } from "@tanstack/react-query";
import { useRef, useState, type FormEvent } from "react";
import { useForm, type FieldPath } from "react-hook-form";
import { api } from "@/shared/api/client";
import { LoadError, LoadFailure } from "@/shared/api/load";
import type { components } from "@/shared/api/schema";
import { SaveAlert, useSave, type SaveFailure } from "@/shared/api/useSave";
import { useFocusOnMount } from "@/shared/lib/useFocusOnMount";
import { Button } from "@/shared/ui/button";
import { ConfirmButton } from "@/shared/ui/confirm";
import { Input } from "@/shared/ui/input";
import { Label } from "@/shared/ui/label";

type View = components["schemas"]["SmsView"];
type Values = { access_key: string; secret_key: string; service_id: string; from: string };

const KEY = ["admin", "sms"];

/**
 * A-215 문자(SMS) 설정(사이트 확장 스펙 3.4). 사이트 모듈이 있을 때만 메뉴에 나온다. 앱 문자 로그인의 인증번호를 네이버 클라우드 SENS 로 보낸다 — 사이트가 발송
 * 함수를 줬으면 그것을 쓰고 이 값은 쓰지 않는다. 시크릿 키는 다시 보이지 않고 빈칸은 「그대로」다(A-201 Turnstile 과 같은 꼴). 저장·시험 발송은 최고 관리자.
 */
export function SmsPage() {
  const heading = useFocusOnMount<HTMLHeadingElement>();
  const sms = useQuery({
    queryKey: KEY,
    // 떠나면 지운다 — 로그아웃 뒤 같은 탭의 다른 계정에게 앞 값이 보이지 않게
    gcTime: 0,
    queryFn: async () => {
      const { data, response } = await api.GET("/api/admin/sms");
      if (!response.ok || !data) throw new LoadError(response.status);
      return data;
    },
  });
  const view = sms.data;
  return (
    <>
      <h2 ref={heading} tabIndex={-1} className="mb-4 text-xl font-semibold outline-none">문자(SMS)</h2>
      {sms.isError && <LoadFailure error={sms.error} failed="문자 설정을 불러오지 못했습니다" />}
      {view && (
        <div className="max-w-lg min-w-0 space-y-4">
          <p className="text-sm">
            {view.phone_login ? "앱 문자 로그인의 인증번호를 보냅니다. " : "이 실행 파일에는 앱 문자 로그인이 없습니다. "}
            {view.custom_sender ? "사이트가 정한 발송 방법을 쓰므로 아래 SENS 값은 쓰지 않습니다." : "네이버 클라우드 SENS 콘솔의 값을 넣으세요."}
          </p>
          {view.warning && <p className="text-sm text-destructive">{view.warning}</p>}
          {view.secret_unreadable && <p className="text-sm text-destructive">저장된 시크릿 키를 열 수 없습니다. 그동안 문자가 나가지 않습니다 — 시크릿 키를 다시 입력하세요.</p>}
          {view.can_manage ? (
            <>
              <SmsForm view={view} />
              <SmsTest />
            </>
          ) : (
            <ReadOnly view={view} />
          )}
        </div>
      )}
    </>
  );
}

function ReadOnly({ view }: { view: View }) {
  return (
    <>
      <dl className="grid grid-cols-[auto_minmax(0,1fr)] gap-x-4 gap-y-1">
        <dt className="font-medium">액세스 키</dt>
        <dd className="[overflow-wrap:anywhere]">{view.access_key || "없음"}</dd>
        <dt className="font-medium">시크릿 키</dt>
        <dd>{view.secret_set ? "설정됨" : "설정되지 않음"}</dd>
        <dt className="font-medium">서비스 ID</dt>
        <dd className="[overflow-wrap:anywhere]">{view.service_id || "없음"}</dd>
        <dt className="font-medium">발신번호</dt>
        <dd>{view.from || "없음"}</dd>
      </dl>
      <p>문자(SMS) 설정은 최고 관리자만 바꿀 수 있습니다</p>
    </>
  );
}

/** 데이터가 온 뒤에 마운트한다. 시크릿 키 칸은 GET 값으로 채우지 않는다(늘 빈 값). */
function SmsForm({ view }: { view: View }) {
  const queries = useQueryClient();
  const form = useForm<Values>({
    defaultValues: { access_key: view.access_key ?? "", secret_key: "", service_id: view.service_id ?? "", from: view.from ?? "" },
  });
  // useSave 는 useMutation 을 쓰지 않는다 — 시크릿 키가 변경 캐시에 남지 않는다
  const save = useSave<Values>({
    send: (values) => api.POST("/api/admin/sms", { body: values }),
    success: "문자 설정을 저장했습니다",
    offline: "서버에 연결하지 못했습니다",
    onSuccess: () => {
      form.setValue("secret_key", "");
      queries.invalidateQueries({ queryKey: KEY });
    },
    focus: (name) => form.setFocus(name as FieldPath<Values>),
  });
  const field = (name: keyof Values, text: string, hint: string) => {
    const id = `sms-${name}`;
    const error = save.fieldErrors[name];
    const ids = [`${id}-hint`, error && `${id}-error`].filter(Boolean).join(" ");
    const secret = name === "secret_key";
    return (
      <div className="min-w-0 space-y-1">
        <Label htmlFor={id}>{text}</Label>
        <Input id={id} autoComplete={secret ? "new-password" : "off"} type={secret ? "password" : "text"} inputMode={name === "from" ? "numeric" : undefined}
          className="w-full min-w-0" aria-invalid={error ? true : undefined} aria-describedby={ids} {...form.register(name)} />
        <p id={`${id}-hint`} className="text-sm text-muted-foreground">{hint}</p>
        {error && <p id={`${id}-error`} className="text-sm text-destructive">{error}</p>}
      </div>
    );
  };
  return (
    <form onSubmit={form.handleSubmit(save.save)} noValidate className="min-w-0 space-y-3">
      {field("access_key", "액세스 키", "네이버 클라우드 API 인증키. 비우면 지웁니다.")}
      {field("secret_key", "시크릿 키", "비워 두면 저장된 시크릿 키를 그대로 둡니다. 저장된 시크릿 키는 다시 보이지 않습니다.")}
      <p className="text-sm">{view.secret_set ? "시크릿 키가 저장되어 있습니다" : "시크릿 키가 없습니다"}</p>
      {field("service_id", "서비스 ID", "SENS 콘솔의 값 그대로(ncp:sms:kr:…:…)")}
      {field("from", "발신번호", "숫자만. SENS 콘솔에 등록한 번호입니다.")}
      <ConfirmButton submit label="문자 설정 저장" title="문자 설정을 저장할까요?" description="관리자 비밀번호를 다시 확인한 뒤 저장합니다" save={save} />
    </form>
  );
}

/** 넣은 번호로 한 통. 실패도 200 이고 이유를 보여 준다. 한 시간에 다섯 번까지. */
function SmsTest() {
  const lock = useRef(false);
  const [pending, setPending] = useState(false);
  const [status, setStatus] = useState("");
  const [failure, setFailure] = useState<SaveFailure | null>(null);
  const [error, setError] = useState("");
  const submit = (e: FormEvent<HTMLFormElement>) => {
    e.preventDefault();
    if (lock.current) return;
    lock.current = true;
    const phone = String(new FormData(e.currentTarget).get("phone"));
    setPending(true);
    setStatus("");
    setFailure(null);
    setError("");
    api
      .POST("/api/admin/sms/test", { body: { phone } })
      .then(({ response, data, error: problem }) => {
        const p = problem as { detail?: unknown; errors?: Record<string, string> } | undefined;
        if (response.ok && data) {
          if (data.sent) setStatus(data.message ?? "");
          else setFailure({ message: data.message ?? "시험 문자를 보내지 못했습니다" });
        } else if (response.status === 422) {
          setError(p?.errors?.phone ?? "휴대폰 번호를 넣으세요");
        } else if (response.status === 429) {
          setFailure({ message: "시험 발송은 한 시간에 5번까지입니다. 잠시 후 다시 시도하세요." });
        } else {
          setFailure({ message: typeof p?.detail === "string" ? p.detail : "시험 문자를 보내지 못했습니다" });
        }
      })
      .catch(() => setFailure({ message: "서버에 연결하지 못했습니다" }))
      .finally(() => {
        lock.current = false;
        setPending(false);
      });
  };
  return (
    <section aria-labelledby="sms-test-title" className="space-y-4 border-t pt-4">
      <h3 id="sms-test-title" className="text-lg font-semibold">시험 문자 보내기</h3>
      <p className="text-sm text-muted-foreground">저장한 설정으로 넣은 번호에 한 통 보냅니다. 한 시간에 다섯 번까지 보낼 수 있습니다.</p>
      <form onSubmit={submit} noValidate className="space-y-4">
        <div className="space-y-1">
          <Label htmlFor="sms-test-phone">받는 휴대폰 번호</Label>
          <Input id="sms-test-phone" name="phone" type="tel" autoComplete="off" className="w-full min-w-0" aria-invalid={error ? true : undefined}
            aria-describedby={error ? "sms-test-phone-error" : undefined} />
          {error && <p id="sms-test-phone-error" className="text-sm text-destructive">{error}</p>}
        </div>
        <Button type="submit" aria-disabled={pending || undefined}>{pending ? "보내는 중…" : "시험 문자 보내기"}</Button>
        <p role="status" className="text-sm">{status}</p>
      </form>
      <SaveAlert failure={failure} />
    </section>
  );
}
