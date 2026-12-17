import { useQuery, useQueryClient } from "@tanstack/react-query";
import { useId, useState } from "react";
import { useForm } from "react-hook-form";
import { api } from "@/shared/api/client";
import { LoadError, LoadFailure } from "@/shared/api/load";
import type { components } from "@/shared/api/schema";
import { useSave } from "@/shared/api/useSave";
import { useFocusOnMount } from "@/shared/lib/useFocusOnMount";
import { ConfirmButton } from "@/shared/ui/confirm";
import { Input } from "@/shared/ui/input";
import { Label } from "@/shared/ui/label";

type View = components["schemas"]["AppApiView"];
type AppKey = components["schemas"]["AppKey"];
type Issued = components["schemas"]["IssuedAppKey"];

const KEY = ["admin", "app-api"];

/**
 * /admin/app-api — 커스텀 API(A-213, 사이트 확장 스펙 4절 PR1). 사이트 확장이 있을 때만 메뉴·라우트가 있다(AdminLayout). 바꾸기는 최고 관리자(can_manage),
 * 발급·폐기는 재확인, 끄기·폐기는 확인 창. 발급한 키는 그 응답으로만 이 화면 상태에 둔다 — 알림·쿼리 캐시에 넣지 않아 화면을 떠나면 다시 볼 수 없다.
 */
export function AppApiPage() {
  const heading = useFocusOnMount<HTMLHeadingElement>();
  const appApi = useQuery({
    queryKey: KEY,
    // 떠나면 지운다 — 로그아웃 뒤 같은 탭의 다른 계정에게 앞 값이 보이지 않게
    gcTime: 0,
    queryFn: async () => {
      const { data, response } = await api.GET("/api/admin/app-api");
      if (!response.ok || !data) throw new LoadError(response.status);
      return data;
    },
  });
  const view = appApi.data;
  return (
    <>
      <h2 ref={heading} tabIndex={-1} className="mb-4 text-xl font-semibold outline-none">커스텀 API</h2>
      <p className="mb-4 max-w-lg text-sm">
        이 실행 파일의 사이트가 더한 앱 API(/api/app/…)를 켜고, 앱이 보낼 키를 발급합니다. 앱은 키를 X-Ondolith-App-Key 머리글로 보냅니다.
      </p>
      {appApi.isError && <LoadFailure error={appApi.error} failed="커스텀 API 설정을 불러오지 못했습니다" />}
      {view && (
        <div className="max-w-lg min-w-0 space-y-6">
          <Toggle view={view} />
          <Routes view={view} />
          <Keys view={view} />
          {!view.can_manage && <p>커스텀 API 는 최고 관리자만 바꿀 수 있습니다</p>}
        </div>
      )}
    </>
  );
}

function Toggle({ view }: { view: View }) {
  const queries = useQueryClient();
  const enabled = view.enabled === true;
  const save = useSave<{ enabled: boolean }>({
    send: (values) => api.POST("/api/admin/app-api", { body: values }),
    success: enabled ? "커스텀 API 를 껐습니다" : "커스텀 API 를 켰습니다",
    onSuccess: () => queries.invalidateQueries({ queryKey: KEY }),
  });
  return (
    <section className="space-y-2">
      <p>{enabled ? "켜져 있습니다." : "꺼져 있습니다. 앱 요청은 모두 「없는 주소」(404)입니다."}</p>
      {view.can_manage &&
        (enabled ? (
          <ConfirmButton label="끄기" title="커스텀 API 를 끌까요?" description="앱 요청이 모두 「없는 주소」(404)가 됩니다" destructive save={save} values={{ enabled: false }} />
        ) : (
          <ConfirmButton label="켜기" title="커스텀 API 를 켤까요?" save={save} values={{ enabled: true }} />
        ))}
    </section>
  );
}

function Routes({ view }: { view: View }) {
  const id = useId();
  const routes = view.routes ?? [];
  return (
    <section aria-labelledby={id} className="space-y-2">
      <h3 id={id} className="font-semibold">사이트 API</h3>
      {routes.length === 0 ? (
        <p>이 실행 파일에는 사이트 API 가 없습니다</p>
      ) : (
        <ul className="space-y-1">
          {routes.map((r) => (
            <li key={`${r.method} ${r.path}`} className="[overflow-wrap:anywhere]"><code>{r.method} {r.path}</code></li>
          ))}
        </ul>
      )}
    </section>
  );
}

function Keys({ view }: { view: View }) {
  const id = useId();
  const queries = useQueryClient();
  const [issued, setIssued] = useState<Issued | null>(null);
  const form = useForm<{ name: string }>({ defaultValues: { name: "" } });
  const save = useSave<{ name: string }, Issued>({
    send: (values) => api.POST("/api/admin/app-api/keys", { body: values }),
    success: "앱 키를 발급했습니다",
    onSuccess: (data) => {
      setIssued(data ?? null);
      form.reset();
      queries.invalidateQueries({ queryKey: KEY });
    },
    focus: () => form.setFocus("name"),
  });
  const error = save.fieldErrors.name;
  return (
    <section aria-labelledby={id} className="space-y-3">
      <h3 id={id} className="font-semibold">앱 키</h3>
      {issued && (
        <div className="space-y-1 rounded-md border p-3">
          <p className="text-sm">「{issued.name}」 키입니다. 이 화면을 떠나면 다시 볼 수 없습니다 — 지금 앱 설정에 옮겨 두세요.</p>
          <code className="block [overflow-wrap:anywhere]">{issued.key}</code>
        </div>
      )}
      {view.can_manage && (
        <form onSubmit={form.handleSubmit(save.save)} noValidate className="min-w-0 space-y-2">
          <div className="min-w-0 space-y-1">
            <Label htmlFor="app-key-name">키 이름</Label>
            <Input id="app-key-name" autoComplete="off" className="w-full min-w-0" aria-invalid={error ? true : undefined}
              aria-describedby={error ? "app-key-name-error" : "app-key-name-hint"} {...form.register("name")} />
            <p id="app-key-name-hint" className="text-sm text-muted-foreground">어느 앱의 키인지 알아볼 이름(1~60자)</p>
            {error && <p id="app-key-name-error" className="text-sm text-destructive">{error}</p>}
          </div>
          <ConfirmButton submit label="키 발급" title="앱 키를 발급할까요?" description="관리자 비밀번호를 다시 확인한 뒤 발급합니다" save={save} />
        </form>
      )}
      {(view.keys ?? []).length > 0 && (
        <table className="w-full text-sm">
          <thead>
            <tr><th className="text-left">이름</th><th className="text-left">만든 날</th><th className="text-left">마지막 사용</th><th className="text-left">상태</th></tr>
          </thead>
          <tbody>
            {(view.keys ?? []).map((k) => (
              <tr key={k.id}>
                <td className="[overflow-wrap:anywhere]">{k.name}</td>
                <td>{k.created_at && new Date(k.created_at).toLocaleString()}</td>
                <td>{k.last_used_at ? new Date(k.last_used_at).toLocaleString() : "없음"}</td>
                <td>
                  {k.revoked_at ? `${new Date(k.revoked_at).toLocaleString()} 폐기` : view.can_manage ? <Revoke row={k} /> : "사용 중"}
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      )}
    </section>
  );
}

/** 줄마다 useSave 하나(ConfirmButton 의 약속). */
function Revoke({ row }: { row: AppKey }) {
  const queries = useQueryClient();
  const save = useSave<null>({
    send: () => api.POST("/api/admin/app-api/keys/{id}/revoke", { params: { path: { id: row.id ?? "" } } }),
    success: `「${row.name}」 키를 폐기했습니다`,
    onSuccess: () => queries.invalidateQueries({ queryKey: KEY }),
  });
  return (
    <ConfirmButton label="폐기" title={`「${row.name}」 키를 폐기할까요?`} description="이 키로 오는 앱 요청은 곧바로 거절됩니다. 되돌릴 수 없습니다" destructive save={save}
      values={null} />
  );
}
