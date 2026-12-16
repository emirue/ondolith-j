import { useQuery, useQueryClient } from "@tanstack/react-query";
import { type FieldPath, useForm } from "react-hook-form";
import { api } from "@/shared/api/client";
import { LoadError, LoadFailure } from "@/shared/api/load";
import type { components } from "@/shared/api/schema";
import { SaveAlert, useSave } from "@/shared/api/useSave";
import { useFocusOnMount } from "@/shared/lib/useFocusOnMount";
import { ConfirmButton } from "@/shared/ui/confirm";
import { Input } from "@/shared/ui/input";
import { Label } from "@/shared/ui/label";

type BackupFile = components["schemas"]["BackupFile"];
type AutoView = components["schemas"]["AutoView"];
type AutoValues = { enabled: boolean; hour: string; keep: string };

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
        <p>파일 저장소가 S3 면 버킷에 둔 파일은 백업 파일에 들어가지 않습니다(업로드 폴더에 남은 파일만 담습니다) — 버킷의 버전 관리를 켜 두세요.</p>
        <p>파일 저장소가 S3 면 자동 백업은 그 버킷의 backups/ 에 올라가고 이 서버에는 남지 않습니다. 버킷의 백업은 앱이 지우지 않습니다 — 보관 기간은 backups/ 접두사에만 수명 주기 규칙을 걸어 정하세요(버킷 전체에 걸면 사진·첨부도 지워집니다). 보관 개수는 버킷에 올리지 못해 이 서버에 남긴 백업에만 적용되고, 그런 날은 작업 로그에 실패로 적습니다.</p>
      </div>
      {backups.isError && <LoadFailure error={backups.error} failed="백업 목록을 불러오지 못했습니다" />}
      {data && (
        <>
          {data.auto && <AutoBackupForm auto={data.auto} />}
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
                  {["만든 시각", "종류", "크기", ""].map((h) => <th key={h} scope="col">{h}</th>)}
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
      <td>{file.auto ? "자동" : "수동"}</td>
      <td>{((file.size ?? 0) / 1024 / 1024).toFixed(1)} MiB</td>
      <td>
        <ConfirmButton label="내려받기" title="백업 내려받기" save={allow} values={id} describedBy={when} />
      </td>
    </tr>
  );
}

/** 서버 시계(zone)로 적는다 — 자동 백업은 서버 시계로 돈다(Lightsail 은 보통 UTC). 브라우저가 모르는 시간대 이름이면 브라우저 시각으로. */
function serverTime(at: string, zone: string) {
  try {
    return `${new Date(at).toLocaleString(undefined, { timeZone: zone })} (${zone})`;
  } catch {
    return new Date(at).toLocaleString();
  }
}

/**
 * 자동 백업(6-E, FR-715). 저장은 superuser + 재인증이라 MailPage 처럼 submit 꼴 확인 단추다(대화상자는 서버가 재인증을 물을 때만). 칸 검사는 서버가 한다 — 422 를 칸 옆에.
 * 마지막·다음·실패 시각은 서버 시계로 적는다. 보관 개수는 자동 묶음만 센다.
 */
function AutoBackupForm({ auto }: { auto: AutoView }) {
  const qc = useQueryClient();
  const zone = auto.zone ?? "";
  const form = useForm<AutoValues>({
    defaultValues: { enabled: auto.enabled === true, hour: String(auto.hour ?? 0), keep: String(auto.keep ?? 7) },
  });
  const save = useSave<AutoValues>({
    send: (v) => api.POST("/api/admin/backups/auto", { body: { enabled: v.enabled, hour: Number(v.hour), keep: Number(v.keep) } }),
    success: "자동 백업 설정을 저장했습니다",
    focus: (field) => form.setFocus(field as FieldPath<AutoValues>),
    onSuccess: () => void qc.invalidateQueries({ queryKey: KEY }),
  });
  const err = save.fieldErrors;
  const described = (id: string, note?: string) => [note, err[id] && `${id}-error`].filter(Boolean).join(" ") || undefined;
  const message = (id: string) => err[id] && <p id={`${id}-error`} className="text-sm text-destructive">{err[id]}</p>;
  return (
    <form onSubmit={form.handleSubmit(save.save)} noValidate>
      <fieldset className="my-4 max-w-lg space-y-3 rounded-md border p-3">
        <legend className="px-1 font-medium">자동 백업</legend>
        <SaveAlert failure={save.failure} />
        <p>마지막 자동 백업: {auto.last_at ? serverTime(auto.last_at, zone) + (auto.last_where ? ` · ${auto.last_where}` : "") : "아직 없습니다"}</p>
        {auto.stale && (
          <p role="alert" className="text-destructive">
            자동 백업을 켜 두었는데 이틀 넘게 만든 백업이 없습니다. 작업 로그에서 「자동 백업」 실패를 확인하세요.
          </p>
        )}
        <p>{auto.enabled && auto.next_at ? `다음 예정: ${serverTime(auto.next_at, zone)}` : "자동 백업이 꺼져 있습니다"}</p>
        {auto.failed_at && (
          <p role="alert" className="text-destructive">
            마지막 자동 백업이 실패했습니다({serverTime(auto.failed_at, zone)}): {auto.failure}
          </p>
        )}
        <div className="flex items-center gap-2">
          <input id="auto-enabled" type="checkbox" {...form.register("enabled")} />
          <Label htmlFor="auto-enabled">자동 백업 켜기</Label>
        </div>
        <div className="space-y-1">
          <Label htmlFor="hour">시각(매일, 서버 시계 {zone})</Label>
          <select id="hour" className="h-8 w-full rounded-lg border border-input bg-transparent px-2.5 text-base md:text-sm" aria-invalid={err.hour ? true : undefined} aria-describedby={described("hour")} {...form.register("hour")}>
            {Array.from({ length: 24 }, (_, h) => <option key={h} value={String(h)}>{h}시</option>)}
          </select>
          {message("hour")}
        </div>
        <div className="space-y-1">
          <Label htmlFor="keep">보관 개수</Label>
          <Input id="keep" type="number" min={1} max={30} autoComplete="off" aria-invalid={err.keep ? true : undefined} aria-describedby={described("keep", "keep-note")} {...form.register("keep")} />
          <p id="keep-note" className="text-sm text-muted-foreground">1~30개. 자동 백업만 셉니다 — 넘으면 새 백업을 다 만든 뒤 오래된 자동 백업부터 지웁니다. 수동으로 만든 백업은 지우지 않습니다.</p>
          {message("keep")}
        </div>
        <p className="text-sm text-muted-foreground">자동 백업은 이 서버의 백업 폴더(backup.dir)에 쌓여 서버와 같은 디스크에 있습니다. 디스크나 서버가 고장 나면 함께 잃으니 내려받은 사본을 서버 밖에 두세요. 하나가 DB 와 올린 파일 전체라 보관 개수만큼 디스크를 씁니다.</p>
        <ConfirmButton submit label="자동 백업 설정 저장" title="자동 백업 설정을 저장할까요?" description="관리자 비밀번호를 다시 확인한 뒤 저장합니다" save={save} />
      </fieldset>
    </form>
  );
}
