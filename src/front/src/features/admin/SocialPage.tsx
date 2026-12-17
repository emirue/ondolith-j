import { useQuery, useQueryClient } from "@tanstack/react-query";
import { Fragment, useId } from "react";
import { useForm, type FieldPath } from "react-hook-form";
import { api } from "@/shared/api/client";
import { LoadError, LoadFailure } from "@/shared/api/load";
import type { components } from "@/shared/api/schema";
import { useSave } from "@/shared/api/useSave";
import { useFocusOnMount } from "@/shared/lib/useFocusOnMount";
import { ConfirmButton } from "@/shared/ui/confirm";
import { Input } from "@/shared/ui/input";
import { Label } from "@/shared/ui/label";

type ProviderView = components["schemas"]["ProviderView"];
type Values = { client_id: string; client_secret: string; enabled: boolean };

const KEY = ["admin", "social"];
const STATES: Record<string, string> = {
  configured: "사용 중",
  disabled: "꺼짐",
  missing: "켜져 있지만 키가 없어 단추가 나오지 않습니다",
  unreadable: "저장된 시크릿을 열 수 없습니다. 다시 입력하세요",
};
const MANAGER_ONLY = "소셜 로그인 설정은 최고 관리자만 바꿀 수 있습니다";

/**
 * /admin/social — 소셜 로그인(A-206). 저장은 superuser 만(can_manage), 메뉴는 settings.update 면 보인다. 프로바이더마다 따로 저장한다.
 * 콜백 주소는 서버가 설정의 사이트 주소로 만든 값이다 — 프로바이더 콘솔에 그대로 넣는다. 길어서 320px 에서 줄을 바꾼다.
 */
export function SocialPage() {
  const heading = useFocusOnMount<HTMLHeadingElement>();
  const social = useQuery({
    queryKey: KEY,
    // 떠나면 지운다 — 로그아웃 뒤 같은 탭의 다른 계정에게 앞 값이 응답 전에 보이지 않게
    gcTime: 0,
    queryFn: async () => {
      const { data, response } = await api.GET("/api/admin/social");
      if (!response.ok || !data) throw new LoadError(response.status);
      return data;
    },
  });
  const view = social.data;
  return (
    <>
      <h2 ref={heading} tabIndex={-1} className="mb-4 text-xl font-semibold outline-none">소셜 로그인</h2>
      <div role="note" className="mb-4 max-w-lg space-y-1 rounded-md border p-3 text-sm">
        <p>구글·카카오·네이버 계정으로 로그인하게 합니다. 회원이 내 정보의 「소셜 연결」에서 먼저 연결한 계정만 로그인됩니다 — 소셜 로그인으로 새 계정을 만들지 않습니다.</p>
        <p>각 프로바이더의 개발자 콘솔에 아래 콜백 주소를 그대로 등록하세요. 주소는 설치할 때 정한 사이트 주소로 만듭니다.</p>
      </div>
      {social.isError && <LoadFailure error={social.error} failed="소셜 로그인 설정을 불러오지 못했습니다" />}
      {view && (
        <div className="max-w-lg min-w-0 space-y-6">
          {(view.providers ?? []).map((p) => (
            <Provider key={p.provider} view={p} canManage={view.can_manage === true} />
          ))}
          {!view.can_manage && <p>{MANAGER_ONLY}</p>}
        </div>
      )}
    </>
  );
}

function Provider({ view, canManage }: { view: ProviderView; canManage: boolean }) {
  const id = useId();
  return (
    <section aria-labelledby={id} className="min-w-0 space-y-3 border-t pt-4">
      <h3 id={id} className="font-semibold">{view.label}</h3>
      <p className="text-sm">{STATES[view.state ?? ""] ?? view.state}</p>
      <div className="min-w-0 space-y-1">
        <p className="text-sm font-medium">콜백 주소</p>
        <code className="block min-w-0 break-all rounded bg-muted px-2 py-1 text-sm">{view.callback_url}</code>
      </div>
      {canManage ? <ProviderForm view={view} /> : <ProviderReadOnly view={view} />}
    </section>
  );
}

function ProviderReadOnly({ view }: { view: ProviderView }) {
  const rows: [string, string][] = [
    ["클라이언트 ID", view.client_id || "없음"],
    ["클라이언트 시크릿", view.secret_set ? "설정됨" : "설정되지 않음"],
    ["로그인 단추", view.enabled ? "켜짐" : "꺼짐"],
  ];
  return (
    <dl className="grid grid-cols-[auto_minmax(0,1fr)] gap-x-4 gap-y-1">
      {rows.map(([name, value]) => (
        <Fragment key={name}>
          <dt className="font-medium">{name}</dt>
          <dd className="[overflow-wrap:anywhere]">{value}</dd>
        </Fragment>
      ))}
    </dl>
  );
}

/** 데이터가 온 뒤에 마운트한다. 시크릿 칸은 GET 값으로 채우지 않는다(늘 빈 값). */
function ProviderForm({ view }: { view: ProviderView }) {
  const queries = useQueryClient();
  const provider = view.provider ?? "";
  const label = view.label ?? provider;
  const form = useForm<Values>({ defaultValues: { client_id: view.client_id ?? "", client_secret: "", enabled: view.enabled === true } });
  // useSave 는 useMutation 을 쓰지 않는다 — 시크릿이 변경 캐시에 남지 않는다
  const save = useSave<Values>({
    send: (values) => api.POST("/api/admin/social", { body: { provider, ...values } }),
    success: `${label} 설정을 저장했습니다`,
    offline: "서버에 연결하지 못했습니다",
    onSuccess: () => {
      form.setValue("client_secret", "");
      queries.invalidateQueries({ queryKey: KEY });
    },
    focus: (name) => form.setFocus(name as FieldPath<Values>),
  });
  const field = (name: "client_id" | "client_secret", text: string, hint?: string) => {
    const id = `${provider}-${name}`;
    const error = save.fieldErrors[name];
    const ids = [hint && `${id}-hint`, error && `${id}-error`].filter(Boolean).join(" ");
    return (
      <div className="min-w-0 space-y-1">
        <Label htmlFor={id}>{text}</Label>
        <Input id={id} autoComplete={name === "client_secret" ? "new-password" : "off"} type={name === "client_secret" ? "password" : "text"}
          className="w-full min-w-0" aria-invalid={error ? true : undefined} aria-describedby={ids || undefined} {...form.register(name)} />
        {hint && <p id={`${id}-hint`} className="text-sm text-muted-foreground">{hint}</p>}
        {error && <p id={`${id}-error`} className="text-sm text-destructive">{error}</p>}
      </div>
    );
  };
  return (
    <form onSubmit={form.handleSubmit(save.save)} noValidate className="min-w-0 space-y-3">
      {field("client_id", "클라이언트 ID")}
      {field("client_secret", "클라이언트 시크릿", "비워 두면 저장된 시크릿을 그대로 둡니다. 저장된 시크릿은 다시 보이지 않습니다.")}
      <div className="flex items-center gap-2">
        <input id={`${provider}-enabled`} type="checkbox" className="size-4" {...form.register("enabled")} />
        <Label htmlFor={`${provider}-enabled`}>로그인 단추 켜기</Label>
      </div>
      <ConfirmButton submit label={`${label} 저장`} title={`${label} 설정을 저장할까요?`} description="관리자 비밀번호를 다시 확인한 뒤 저장합니다" save={save} />
    </form>
  );
}
