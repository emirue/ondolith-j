import { zodResolver } from "@hookform/resolvers/zod";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { useRef, useState } from "react";
import { useForm, type FieldPath } from "react-hook-form";
import { z } from "zod";
import { api } from "@/shared/api/client";
import { LoadError, LoadFailure } from "@/shared/api/load";
import type { components } from "@/shared/api/schema";
import { SaveAlert, useSave } from "@/shared/api/useSave";
import { useFocusOnMount } from "@/shared/lib/useFocusOnMount";
import { Button } from "@/shared/ui/button";
import { ConfirmButton } from "@/shared/ui/confirm";
import { Input } from "@/shared/ui/input";
import { Label } from "@/shared/ui/label";

type View = components["schemas"]["PaymentView"];

const KEY = ["admin", "shop", "payment"];
const STATE_TEXT: Record<string, string> = { disabled: "사용 안 함", missing: "키 없음", unreadable: "열 수 없음", configured: "사용 중" };
const VERIFY_TEXT: Record<string, string> = { accepted: "연결되었습니다", rejected: "키가 거부되었습니다", unreachable: "토스에 닿지 못했습니다" };
// 서버 PaymentSettingsController.WIDGET 과 같은 글자. 위젯(주문서형·결제창형) 키는 이 결제창이 받지 않는다(3-D PD-2) — 그 밖의 꼴은 서버 422 가 칸 옆에 보인다
const WIDGET = "결제창(구버전)·API 개별 연동 키(…_ck_…/…_sk_…)를 넣으세요";
// 서버 PaymentSettingsController.WEBHOOK_ERROR 와 같은 글자(3-E PE-3)
const WEBHOOK = "보안 키는 64자 16진수입니다";
// 3-E 스펙 2.6 문구와 7절 「보안 키 유출」 처분(재발급 안내)
const WEBHOOK_GUIDE =
  "개발자센터 API 키 메뉴의 보안 키. 웹훅 서명 검증에만 쓰고, 연결 확인으로는 확인하지 못합니다. 비워 두면 웹훅을 받지 않습니다(결제는 됩니다). 재발급하면 여기에도 새 키를 넣으세요.";
const schema = z.object({
  provider: z.string(),
  client_key: z.string().refine((v) => !/^(test|live)_gck_/.test(v), WIDGET),
  secret_key: z.string().refine((v) => !/^(test|live)_gsk_/.test(v), WIDGET),
  webhook_key: z.string().refine((v) => v === "" || /^[0-9a-fA-F]{64}$/.test(v), WEBHOOK),
});
type Values = z.infer<typeof schema>;

/** /admin/shop/payment — 결제 설정(A-209, 3-D 6.4). 저장은 최고 관리자 + 재인증(can_manage), 연결 확인은 settings.update 면 누구나. */
export function PaymentPage() {
  const heading = useFocusOnMount<HTMLHeadingElement>();
  const payment = useQuery({
    queryKey: KEY,
    // 떠나면 지운다 — 로그아웃 뒤 같은 탭의 다른 계정에게 앞 사람의 값이 응답 전에 보이지 않게
    gcTime: 0,
    queryFn: async () => {
      const { data, response } = await api.GET("/api/admin/shop/payment");
      if (!response.ok || !data) throw new LoadError(response.status);
      return data;
    },
  });
  const view = payment.data;
  return (
    <>
      <h2 ref={heading} tabIndex={-1} className="mb-4 text-xl font-semibold outline-none">결제 설정</h2>
      {payment.isError && <LoadFailure error={payment.error} failed="결제 설정을 불러오지 못했습니다" />}
      {view && (
        <div className="max-w-lg space-y-4">
          <p>
            상태: {STATE_TEXT[view.state ?? ""]}
            {view.mode === "test" && <span className="ml-2 rounded-md border px-2 py-0.5 text-sm">테스트 키</span>}
          </p>
          <PaymentForm view={view} />
          <Verify />
        </div>
      )}
    </>
  );
}

/** 데이터가 온 뒤에 마운트한다 — defaultValues 는 첫 그리기 값만 쓴다. 시크릿·보안 키 칸은 늘 빈 값이다(응답에 둘 다 없다). */
function PaymentForm({ view }: { view: View }) {
  const queries = useQueryClient();
  const form = useForm<Values>({
    resolver: zodResolver(schema),
    defaultValues: { provider: view.provider ?? "", client_key: view.client_key ?? "", secret_key: "", webhook_key: "" },
  });
  // useSave 는 useMutation 을 쓰지 않는다 — 시크릿이 변경 캐시에 남지 않는다
  const save = useSave<Values>({
    // 보안 키는 넣었을 때만 싣는다 — 없으면 서버가 빈 칸과 같이 「그대로」로 읽는다(orEmpty)
    send: ({ webhook_key, ...body }) => api.POST("/api/admin/shop/payment", { body: webhook_key ? { ...body, webhook_key } : body }),
    success: "결제 설정을 저장했습니다",
    offline: "서버에 연결하지 못했습니다",
    onSuccess: () => {
      form.setValue("secret_key", ""); // 저장한 시크릿·보안 키는 칸에 남기지 않는다
      form.setValue("webhook_key", "");
      void queries.invalidateQueries({ queryKey: KEY });
    },
    focus: (name) => form.setFocus(name as FieldPath<Values>),
  });
  const error = (name: FieldPath<Values>) => form.formState.errors[name]?.message ?? save.fieldErrors[name];
  const describe = (name: FieldPath<Values>, hint?: string) => {
    const ids = [hint && `${name}-hint`, error(name) && `${name}-error`].filter(Boolean).join(" ");
    return { "aria-invalid": error(name) ? true : undefined, "aria-describedby": ids || undefined };
  };
  const errorLine = (name: FieldPath<Values>) => error(name) && <p id={`${name}-error`} className="text-sm text-destructive">{error(name)}</p>;
  const secretHint = view.secret_key_set ? "저장됨 — 바꿀 때만 입력" : undefined;
  return (
    <form onSubmit={form.handleSubmit(save.save)} noValidate className="space-y-4">
      <SaveAlert failure={save.failure} />
      {!view.can_manage && <p>최고 관리자만 저장할 수 있습니다</p>}
      {/* 칸·저장 단추는 fieldset 하나로 끈다 — 막는 것은 서버다 */}
      <fieldset disabled={!view.can_manage} className="space-y-4">
        <div className="space-y-1">
          <Label htmlFor="provider">결제사</Label>
          <select id="provider" className="h-8 w-full rounded-lg border border-input bg-transparent px-2.5 text-base md:text-sm" {...describe("provider")} {...form.register("provider")}>
            <option value="">사용 안 함</option>
            <option value="toss">토스페이먼츠</option>
          </select>
          {errorLine("provider")}
        </div>
        <div className="space-y-1">
          <Label htmlFor="client_key">클라이언트 키</Label>
          <Input id="client_key" autoComplete="off" {...describe("client_key")} {...form.register("client_key")} />
          {errorLine("client_key")}
        </div>
        <div className="space-y-1">
          <Label htmlFor="secret_key">시크릿 키</Label>
          <Input id="secret_key" type="password" autoComplete="new-password" {...describe("secret_key", secretHint)} {...form.register("secret_key")} />
          {secretHint && <p id="secret_key-hint" className="text-sm text-muted-foreground">{secretHint}</p>}
          {errorLine("secret_key")}
        </div>
        <div className="space-y-1">
          <Label htmlFor="webhook_key">웹훅 보안 키</Label>
          <Input id="webhook_key" type="password" autoComplete="new-password" {...describe("webhook_key", WEBHOOK_GUIDE)} {...form.register("webhook_key")} />
          <p id="webhook_key-hint" className="text-sm text-muted-foreground">{view.webhook_key_set && "저장됨 — 바꿀 때만 입력. "}{WEBHOOK_GUIDE}</p>
          {errorLine("webhook_key")}
        </div>
        <ConfirmButton submit label="저장" title="결제 설정을 저장할까요?" description="관리자 비밀번호를 다시 확인한 뒤 저장합니다" save={save} />
      </fieldset>
    </form>
  );
}

/**
 * 연결 확인(PD-10). 늘 200 이라 useSave 의 성공 갈래를 탈 수 없다 — 결과는 응답 본문으로 그린다. 본문이 없다(저장된 키로 한다 — 폼 값을 보내지 않는다).
 * 구역 status 는 처음부터 빈 채로 그린다(WCAG 4.1.3). 누를 때마다 바깥 호출이 하나라 동기 잠금으로 두 번 보내지 않는다.
 */
function Verify() {
  const lock = useRef(false);
  const [pending, setPending] = useState(false);
  const [status, setStatus] = useState("");
  const [failure, setFailure] = useState<string | null>(null);
  const verify = () => {
    if (lock.current) return;
    lock.current = true;
    setPending(true);
    setStatus("");
    setFailure(null);
    api
      .POST("/api/admin/shop/payment/verify")
      .then(({ data, error, response }) => {
        const detail = (error as { detail?: unknown } | undefined)?.detail;
        if (data) setStatus(VERIFY_TEXT[data.result ?? ""] ?? "");
        else if (response.status === 429) setFailure("연결 확인은 한 시간에 다섯 번까지 할 수 있습니다. 나중에 다시 시도하세요.");
        else setFailure(typeof detail === "string" && (response.status === 403 || response.status === 409) ? detail : "연결을 확인하지 못했습니다");
      })
      .catch(() => setFailure("서버에 연결하지 못했습니다"))
      .finally(() => {
        lock.current = false;
        setPending(false);
      });
  };
  return (
    <section aria-labelledby="payment-verify-title" className="space-y-2 border-t pt-4">
      <h3 id="payment-verify-title" className="text-lg font-semibold">연결 확인</h3>
      <p className="text-sm text-muted-foreground">연결 확인은 저장된 키로 합니다</p>
      <Button type="button" aria-disabled={pending || undefined} onClick={verify}>{pending ? "확인 중…" : "연결 확인"}</Button>
      <p role="status" className="text-sm">{status}</p>
      {failure && <p role="alert" className="text-sm text-destructive">{failure}</p>}
    </section>
  );
}
