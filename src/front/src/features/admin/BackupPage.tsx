import { useQuery, useQueryClient } from "@tanstack/react-query";
import { api } from "@/shared/api/client";
import { LoadError, LoadFailure } from "@/shared/api/load";
import type { components } from "@/shared/api/schema";
import { useSave } from "@/shared/api/useSave";
import { useFocusOnMount } from "@/shared/lib/useFocusOnMount";
import { ConfirmButton } from "@/shared/ui/confirm";

type BackupFile = components["schemas"]["BackupFile"];

const KEY = ["admin", "backups"];

/**
 * /admin/backup — 백업 내려받기(A-604, 6-D). superuser 만 쓴다 — 다른 관리자는 서버 403 이라 「권한이 없습니다」다.
 * 만들기는 202 로 맡기고, 목록의 state 가 running 인 동안만 intervalMs 마다 다시 읽는다(관리자 경로 한도 IP 분당 60 을 나눠 쓰므로 5초).
 * 내려받기는 줄마다 허락(POST — 재인증·작업 로그)을 받은 뒤 파일 주소로 옮긴다. 묶음을 메모리에 올리지 않고 브라우저가 파일로 받는다
 * (Content-Disposition: attachment 라 화면은 남는다). 허락 단추는 useSave 의 잠금으로 보내는 동안 다시 눌리지 않고, 받기 시작하면 다시 살아난다(FR-727).
 * ponytail: 허락과 GET 사이에 재인증 창(15분)이 닫히면 JSON 403 문서로 옮겨 간다 — 허락 직후에 옮기므로 그 틈은 밀리초다.
 */
export function BackupPage({ intervalMs = 5000 }: { intervalMs?: number }) {
  const heading = useFocusOnMount<HTMLHeadingElement>();
  const qc = useQueryClient();
  const backups = useQuery({
    queryKey: KEY,
    // 떠나면 지운다 — 로그아웃 뒤 같은 탭의 다른 계정에게 앞 목록이 보이지 않게
    gcTime: 0,
    refetchInterval: (q) => (q.state.data?.state === "running" ? intervalMs : false),
    queryFn: async () => {
      const { data, response } = await api.GET("/api/admin/backups");
      if (!response.ok || !data) throw new LoadError(response.status);
      return data;
    },
  });
  const create = useSave<undefined>({
    send: () => api.POST("/api/admin/backups"),
    success: "백업을 만들기 시작했습니다. 다 만들면 아래 목록에 나옵니다",
    onSuccess: () => void qc.invalidateQueries({ queryKey: KEY }),
  });
  const data = backups.data;
  const files = data?.files ?? [];
  return (
    <>
      <h2 ref={heading} tabIndex={-1} className="mb-4 text-xl font-semibold outline-none">백업</h2>
      <div role="note" className="mb-4 space-y-1 rounded-md border p-3 text-sm">
        <p>백업 파일 하나에 DB 덤프와 올린 파일(사진·첨부)이 모두 들어 있습니다. 회원 이메일·비밀번호 해시·주문과 봉인된 비밀(SMTP 비밀번호·결제 키)도 들어 있고, 암호화하지 않습니다. 받은 파일은 안전한 곳에 두세요.</p>
        <p>설정 파일(ondolith-j.properties — seal.key·DB 비밀번호·origin.secret)은 넣지 않습니다. 설정 파일을 따로 보관하지 않으면 복원해도 봉인된 값이 열리지 않습니다. 백업 파일과 설정 파일은 같은 곳에 두지 마세요.</p>
        <p>로그인 세션은 넣지 않습니다 — 복원한 사이트에서는 모두 다시 로그인합니다. 복원 절차는 docs/deploy.md 9절에 있습니다.</p>
      </div>
      {backups.isError && <LoadFailure error={backups.error} failed="백업 목록을 불러오지 못했습니다" />}
      {data && (
        <>
          <ConfirmButton label="지금 백업 만들기" title="백업 만들기" save={create} values={undefined} />
          <p role="status" className="my-2">
            {data.state === "running" ? "백업을 만드는 중입니다…" : data.state === "done" ? "백업을 다 만들었습니다" : null}
          </p>
          {data.state === "failed" && <p role="alert" className="my-2 text-destructive">백업을 만들지 못했습니다: {data.error}</p>}
          {files.length === 0 ? (
            <p>아직 만든 백업이 없습니다</p>
          ) : (
            <table aria-label="백업 파일" className="w-full text-left text-sm">
              <thead>
                <tr>
                  {["만든 시각", "크기", ""].map((h) => <th key={h} scope="col">{h}</th>)}
                </tr>
              </thead>
              <tbody>
                {files.map((f) => <Row key={f.id} file={f} />)}
              </tbody>
            </table>
          )}
        </>
      )}
    </>
  );
}

/** 줄 하나 — 확인 단추 하나에 useSave 하나(confirm.tsx). */
function Row({ file }: { file: BackupFile }) {
  const id = file.id ?? "";
  const allow = useSave<string>({
    send: (v) => api.POST("/api/admin/backups/{id}/download", { params: { path: { id: v } } }),
    success: "내려받기를 시작합니다",
    onSuccess: () => {
      const href = `/api/admin/backups/${encodeURIComponent(id)}`;
      window.location.assign(href);
    },
  });
  const when = `backup-${id}`;
  return (
    <tr>
      <td id={when}>{file.created_at && new Date(file.created_at).toLocaleString()}</td>
      <td>{((file.size ?? 0) / 1024 / 1024).toFixed(1)} MiB</td>
      <td>
        <ConfirmButton label="내려받기" title="백업 내려받기" save={allow} values={id} describedBy={when} />
      </td>
    </tr>
  );
}
