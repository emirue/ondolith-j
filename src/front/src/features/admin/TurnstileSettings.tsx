import { useQuery, useQueryClient } from "@tanstack/react-query";
import { useId } from "react";
import { useForm, type FieldPath } from "react-hook-form";
import { api } from "@/shared/api/client";
import { LoadError, LoadFailure } from "@/shared/api/load";
import type { components } from "@/shared/api/schema";
import { useSave } from "@/shared/api/useSave";
import { ConfirmButton } from "@/shared/ui/confirm";
import { Input } from "@/shared/ui/input";
import { Label } from "@/shared/ui/label";

type View = components["schemas"]["TurnstileView"];
type Values = { site_key: string; secret_key: string };

const KEY = ["admin", "turnstile"];
const TITLE = "자동 입력 방지(Cloudflare Turnstile)";

/**
 * A-201 의 Turnstile 구역(6-G, FR-216). 두 키가 다 있을 때만 가입·비밀번호 찾기·새 글·댓글 폼에 확인이 붙는다.
 * 저장은 superuser + 재인증(can_manage) — 원문은 settings.update 로 충분하다고 본다(decisions.md 「Phase 6-G 구현 결과」 사용자 확인).
 * 비밀 키는 다시 보이지 않고 빈칸은 「그대로」다(소셜 로그인 A-206 과 같은 꼴).
 */
export function TurnstileSettings() {
  const id = useId();
  const turnstile = useQuery({
    queryKey: KEY,
    // 떠나면 지운다 — 로그아웃 뒤 같은 탭의 다른 계정에게 앞 값이 보이지 않게
    gcTime: 0,
    queryFn: async () => {
      const { data, response } = await api.GET("/api/admin/turnstile");
      if (!response.ok || !data) throw new LoadError(response.status);
      return data;
    },
  });
  const view = turnstile.data;
  return (
    <section aria-labelledby={id} className="mt-8 max-w-lg min-w-0 space-y-3">
      <h3 id={id} className="font-semibold">{TITLE}</h3>
      <p className="text-sm">
        사이트 키와 비밀 키를 둘 다 넣으면 가입·비밀번호 찾기·새 글·댓글 폼에 확인이 붙습니다. 키는 Cloudflare 대시보드의 Turnstile 에서 받습니다.
      </p>
      {turnstile.isError && <LoadFailure error={turnstile.error} failed="자동 입력 방지 설정을 불러오지 못했습니다" />}
      {view?.secret_unreadable && (
        <p className="text-sm text-destructive">저장된 비밀 키를 열 수 없습니다. 그동안 네 폼은 확인할 수 없다며 거절됩니다 — 비밀 키를 다시 입력하세요.</p>
      )}
      {view && (view.can_manage ? <TurnstileForm view={view} /> : <ReadOnly view={view} />)}
    </section>
  );
}

function ReadOnly({ view }: { view: View }) {
  return (
    <>
      <dl className="grid grid-cols-[auto_minmax(0,1fr)] gap-x-4 gap-y-1">
        <dt className="font-medium">사이트 키</dt>
        <dd className="[overflow-wrap:anywhere]">{view.site_key || "없음"}</dd>
        <dt className="font-medium">비밀 키</dt>
        <dd>{view.secret_set ? "설정됨" : "설정되지 않음"}</dd>
      </dl>
      <p>자동 입력 방지 설정은 최고 관리자만 바꿀 수 있습니다</p>
    </>
  );
}

/** 데이터가 온 뒤에 마운트한다. 비밀 키 칸은 GET 값으로 채우지 않는다(늘 빈 값). */
function TurnstileForm({ view }: { view: View }) {
  const queries = useQueryClient();
  const form = useForm<Values>({ defaultValues: { site_key: view.site_key ?? "", secret_key: "" } });
  // useSave 는 useMutation 을 쓰지 않는다 — 비밀 키가 변경 캐시에 남지 않는다
  const save = useSave<Values>({
    send: (values) => api.POST("/api/admin/turnstile", { body: values }),
    success: "자동 입력 방지 설정을 저장했습니다",
    offline: "서버에 연결하지 못했습니다",
    onSuccess: () => {
      form.setValue("secret_key", "");
      queries.invalidateQueries({ queryKey: KEY });
      // 공개 폼의 위젯이 새 사이트 키를 읽게
      queries.invalidateQueries({ queryKey: ["site"] });
    },
    focus: (name) => form.setFocus(name as FieldPath<Values>),
  });
  const field = (name: keyof Values, text: string, hint: string) => {
    const id = `turnstile-${name}`;
    const error = save.fieldErrors[name];
    const ids = [`${id}-hint`, error && `${id}-error`].filter(Boolean).join(" ");
    return (
      <div className="min-w-0 space-y-1">
        <Label htmlFor={id}>{text}</Label>
        <Input id={id} autoComplete={name === "secret_key" ? "new-password" : "off"} type={name === "secret_key" ? "password" : "text"}
          className="w-full min-w-0" aria-invalid={error ? true : undefined} aria-describedby={ids} {...form.register(name)} />
        <p id={`${id}-hint`} className="text-sm text-muted-foreground">{hint}</p>
        {error && <p id={`${id}-error`} className="text-sm text-destructive">{error}</p>}
      </div>
    );
  };
  return (
    <form onSubmit={form.handleSubmit(save.save)} noValidate className="min-w-0 space-y-3">
      {field("site_key", "사이트 키", "비우면 꺼집니다. 사이트 키는 공개 값입니다.")}
      {field("secret_key", "비밀 키", "비워 두면 저장된 비밀 키를 그대로 둡니다. 저장된 비밀 키는 다시 보이지 않습니다.")}
      <p className="text-sm">{view.secret_set ? "비밀 키가 저장되어 있습니다" : "비밀 키가 없습니다"}</p>
      <ConfirmButton submit label="Turnstile 저장" title="자동 입력 방지 설정을 저장할까요?" description="관리자 비밀번호를 다시 확인한 뒤 저장합니다" save={save} />
    </form>
  );
}
