import { useQuery, useQueryClient } from "@tanstack/react-query";
import { Link, Navigate, useSearchParams } from "react-router";
import { api } from "@/shared/api/client";
import { useSave } from "@/shared/api/useSave";
import { useFocusOnMount } from "@/shared/lib/useFocusOnMount";
import { ConfirmButton } from "@/shared/ui/confirm";
import { socialLabel } from "./social";
import { useMe } from "./useMe";

const KEY = ["me", "connections"];

/** 연결 콜백이 돌려준 짧은 코드(서버가 고른 상수 셋). 그 밖의 값은 보이지 않는다. */
const RESULTS = new Map([
  ["connected", "연결했습니다"],
  ["taken", "이미 다른 계정에 연결된 소셜 계정이거나, 이 프로바이더가 이미 연결되어 있습니다"],
  ["failed", "연결하지 못했습니다. 다시 시도하세요"],
]);

/**
 * /me/connections — 소셜 연결(P-111). 연결·해제는 회원 재인증을 거친다. 연결은 인가 주소로 문서째 옮겨 가고, 결과는 콜백이 ?social= 로 돌려준다.
 * 비밀번호 없는 계정의 마지막 연결은 서버가 422 로 막는다 — 화면은 미리 알리기만 한다.
 */
export function MeConnectionsPage() {
  const heading = useFocusOnMount<HTMLHeadingElement>();
  const me = useMe();
  const [params] = useSearchParams();
  const result = RESULTS.get(params.get("social") ?? "");
  return (
    <main className="mx-auto max-w-lg p-6">
      <h1 ref={heading} tabIndex={-1} className="mb-4 text-2xl font-semibold outline-none">소셜 연결</h1>
      {result && <p role="status" className="mb-4 rounded-md border p-3 text-sm">{result}</p>}
      {me.isError && <p role="alert">내 정보를 불러오지 못했습니다</p>}
      {me.data && !me.data.user && <Navigate to="/login?next=%2Fme%2Fconnections" replace />}
      {me.data?.user && <Connections />}
    </main>
  );
}

function Connections() {
  const list = useQuery({
    queryKey: KEY,
    queryFn: async () => {
      const { data, response } = await api.GET("/api/me/connections");
      if (!response.ok || !data) throw new Error(`connections ${response.status}`);
      return data;
    },
  });
  // 로그인 화면과 같은 목록 — 켜져 있고 키가 있는 프로바이더
  const providers = useQuery({
    queryKey: ["auth", "social"],
    queryFn: async () => {
      const { data, response } = await api.GET("/api/auth/social/providers");
      if (!response.ok || !data) throw new Error(`social providers ${response.status}`);
      return data.providers ?? [];
    },
  });
  if (list.isError) return <p role="alert">연결 목록을 불러오지 못했습니다</p>;
  if (!list.data) return null;
  const connections = list.data.connections ?? [];
  const connected = new Set(connections.map((c) => c.provider));
  const more = (providers.data ?? []).filter((p) => !connected.has(p));
  return (
    <div className="space-y-4">
      {!list.data.has_password && (
        <p className="text-sm">
          비밀번호가 없는 계정입니다. 마지막 연결은 해제할 수 없습니다 — 먼저 <Link to="/password/reset" className="underline">비밀번호 찾기</Link>로 비밀번호를 설정하세요.
          비밀번호가 없으면 다시 확인을 물을 때 소셜로 다시 로그인해야 합니다.
        </p>
      )}
      {connections.length === 0 ? (
        <p>연결된 소셜 계정이 없습니다.</p>
      ) : (
        <ul aria-label="연결된 계정" className="divide-y rounded-md border">
          {connections.map((c) => (
            <li key={c.provider} className="flex flex-wrap items-center justify-between gap-2 p-3">
              <span>
                <span className="font-medium">{socialLabel(c.provider ?? "")}</span>
                <span className="ml-2 text-sm text-muted-foreground">{c.connected_at ? new Date(c.connected_at).toLocaleDateString("ko-KR") : ""} 연결</span>
              </span>
              <Unlink provider={c.provider ?? ""} />
            </li>
          ))}
        </ul>
      )}
      {more.length > 0 && (
        <div className="flex flex-wrap gap-2">
          {more.map((p) => <Connect key={p} provider={p} />)}
        </div>
      )}
    </div>
  );
}

function Connect({ provider }: { provider: string }) {
  const label = socialLabel(provider);
  const save = useSave<void, { authorize_url?: string }>({
    send: () => api.POST("/api/me/connections/{provider}", { params: { path: { provider } } }),
    success: `${label} 연결 화면으로 갑니다`,
    offline: "서버에 연결하지 못했습니다",
    reauthPath: "/api/me/reauth",
    onSuccess: (data) => {
      if (data?.authorize_url) window.location.assign(data.authorize_url);
    },
  });
  return <ConfirmButton label={`${label} 연결`} title={`${label} 계정을 연결할까요?`} passwordLabel="비밀번호 재확인" save={save} values={undefined} />;
}

function Unlink({ provider }: { provider: string }) {
  const label = socialLabel(provider);
  const queries = useQueryClient();
  const save = useSave<void>({
    send: () => api.DELETE("/api/me/connections/{provider}", { params: { path: { provider } } }),
    success: `${label} 연결을 해제했습니다`,
    offline: "서버에 연결하지 못했습니다",
    reauthPath: "/api/me/reauth",
    onSuccess: () => void queries.invalidateQueries({ queryKey: KEY }),
  });
  return (
    <ConfirmButton ask destructive label={`${label} 연결 해제`} title={`${label} 연결을 해제할까요?`} description="해제하면 이 소셜 계정으로 로그인할 수 없습니다" passwordLabel="비밀번호 재확인"
      save={save} values={undefined} />
  );
}
