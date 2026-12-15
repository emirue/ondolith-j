import { useQuery, useQueryClient } from "@tanstack/react-query";
import { useEffect, useId, useRef, useState } from "react";
import { useMe } from "@/features/auth/useMe";
import { api } from "@/shared/api/client";
import { LoadError, LoadFailure } from "@/shared/api/load";
import type { components } from "@/shared/api/schema";
import { useSave } from "@/shared/api/useSave";
import type { SiteTheme } from "@/features/site/applyTheme";
import { useFocusOnMount } from "@/shared/lib/useFocusOnMount";
import { Button } from "@/shared/ui/button";
import { ConfirmButton } from "@/shared/ui/confirm";
import { Input } from "@/shared/ui/input";
import { Label } from "@/shared/ui/label";
import { declarationTheme, ThemePreview } from "./ThemePreview";

type ThemeRow = components["schemas"]["ThemeRow"];
type ThemeList = components["schemas"]["ThemeList"];

/** 상태 문구(1-D 스펙 7.1). 활성 키가 대체됐으면(선택됐지만 못 쓴다) 「선택됨」이 깨짐·요구 문구보다 앞선다. */
function stateLabel(row: ThemeRow, list: ThemeList) {
  if (row.key === list.effective_key) return "사용 중";
  if (row.key === list.active_key) return "선택됨";
  if (row.state === "invalid") return "깨짐";
  if (row.state === "requires") return "코어 버전 필요";
  return "—";
}

/** 미리보기 상자에 보일 것. theme 이 null 이면 못 쓰는 선언, "failed" 는 상세를 못 읽음 */
type Shown = { name: string; theme: SiteTheme | null } | "failed";

/** /admin/themes — 테마 목록·켜기·삭제(A-202). 이름·저자는 글자로만 그린다. */
export function ThemesPage() {
  const heading = useFocusOnMount<HTMLHeadingElement>();
  const queries = useQueryClient();
  const can = useMe().data?.can;
  const themes = useQuery({
    queryKey: ["admin", "themes"],
    // 떠나면 지운다 — 로그아웃 뒤 같은 탭의 다른 계정에게 앞 사람의 행이 응답 전에 보이지 않게
    gcTime: 0,
    queryFn: async () => {
      const { data, response } = await api.GET("/api/admin/themes");
      if (!response.ok || !data) throw new LoadError(response.status);
      return data;
    },
  });
  // 누른 단추가 다시 읽은 뒤 사라지면 초점이 갈 곳이 없다 — 초점이 body 일 때만 h2 로 옮긴다(MenusPage 와 같다)
  const lost = useRef(false);
  useEffect(() => {
    if (!lost.current) return;
    lost.current = false;
    if (document.activeElement === document.body) heading.current?.focus();
  }, [themes.dataUpdatedAt]);
  const changed = () => {
    lost.current = true;
    void queries.invalidateQueries({ queryKey: ["admin", "themes"] });
  };
  const list = themes.data;
  const [shown, setShown] = useState<Shown | null>(null);
  const latest = useRef(0);
  // 행의 미리보기: GET 상세만 읽고(쓰기 요청 없음) 상자에 적용한다. 늦게 온 앞 응답은 버린다
  const preview = async (row: ThemeRow) => {
    const mine = ++latest.current;
    const got = await api.GET("/api/admin/themes/{key}", { params: { path: { key: row.key ?? "" } } }).catch(() => null);
    if (mine === latest.current) setShown(got?.response.ok && got.data ? { name: row.name ?? "", theme: got.data.theme ?? null } : "failed");
  };
  return (
    <>
      <h2 ref={heading} tabIndex={-1} className="mb-4 text-xl font-semibold outline-none">테마 목록</h2>
      {themes.isError && <LoadFailure error={themes.error} failed="테마 목록을 불러오지 못했습니다" />}
      {list && (
        <>
          {list.dev_build && <p className="mb-4 text-sm">개발 빌드라서 테마가 요구하는 코어 버전을 비교하지 않습니다</p>}
          <table aria-label="테마 목록" className="w-full text-left text-sm">
            <thead>
              <tr>
                {["이름", "키", "저자", "버전", "구분", "상태", "작업"].map((h) => <th key={h} scope="col">{h}</th>)}
              </tr>
            </thead>
            <tbody>
              {(list.items ?? []).map((row) => (
                <tr key={row.key}>
                  <td className="break-words">{row.name}</td>
                  <td><code className="break-all">{row.key}</code></td>
                  <td className="break-words">{row.author}</td>
                  <td>{row.version}</td>
                  <td>{row.builtin ? "내장" : "사용자 정의"}</td>
                  <td>{stateLabel(row, list)}</td>
                  <td>
                    <Button type="button" variant="outline" onClick={() => void preview(row)}>미리보기</Button>
                    {row.key !== list.active_key && (
                      <>
                        {can?.["theme.activate"] === true && row.state === "ok" && <ActivateButton row={row} changed={changed} focus={() => heading.current?.focus()} />}
                        {can?.["theme.upload"] === true && !row.builtin && <DeleteButton row={row} changed={changed} />}
                      </>
                    )}
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
          {shown && (
            <section aria-label="미리보기" className="mt-6">
              {shown === "failed" ? (
                <p role="alert" className="text-sm text-destructive">미리보기를 불러오지 못했습니다</p>
              ) : (
                <>
                  <h3 className="mb-2 text-lg font-semibold">{`미리보기: ${shown.name}`}</h3>
                  {shown.theme ? <ThemePreview theme={shown.theme} /> : <p className="text-sm">미리볼 수 없는 테마입니다</p>}
                </>
              )}
            </section>
          )}
        </>
      )}
      {can?.["theme.upload"] === true && (
        <UploadForm
          changed={changed}
          focus={() => heading.current?.focus()}
          preview={(d) => {
            latest.current++;
            setShown({ name: typeof d.name === "string" ? d.name : "올리기 전 선언", theme: declarationTheme(d) });
          }}
        />
      )}
    </>
  );
}

// 서버 필터와 같다(본문 1 MiB). 넘는 파일은 읽지 않고 요청 없이 돌려보낸다
const MAX_BYTES = 1024 * 1024;

type Declaration = Record<string, unknown>;

/**
 * 「테마 올리기」(A-203). 파일을 브라우저가 읽어 JSON 으로 파싱해 보낸다(multipart 아님). 재인증은 ConfirmButton 이 맡는다(ask 없이 바로 보내고, 서버가 물으면 비밀번호 칸이 뜬다).
 * 422 errors 는 경로: 서버 문구를 글자로 보인다 — 요청 값은 되비추지 않는다. 올린 즉시 켜지 않는다.
 * 파일 칸에 끌어다 놓아도 된다(FR-721, 6-A). 받은 파일은 칸에도 넣어 칸의 이름 표시와 올라가는 선언이 같다.
 * 두 개 이상이거나 JSON 이 아니거나 1 MiB 를 넘으면 칸 오류만 보이고 앞서 고른 파일·선언은 그대로 둔다.
 */
function UploadForm({ changed, focus, preview }: { changed: () => void; focus: () => void; preview: (d: Declaration) => void }) {
  const fileId = useId();
  const noteId = useId();
  const file = useRef<HTMLInputElement>(null);
  const errors = useRef<HTMLUListElement>(null);
  const [declaration, setDeclaration] = useState<Declaration | null>(null);
  const [fileError, setFileError] = useState<string | null>(null);
  const save = useSave<Declaration>({
    send: (body) => api.POST("/api/admin/themes", { body }),
    success: "테마를 올렸습니다",
    focus: () => errors.current?.focus(),
    onSuccess: () => {
      if (file.current) file.current.value = "";
      setDeclaration(null);
      setFileError(null);
      changed();
      focus();
    },
  });

  const read = async (picked: File | undefined) => {
    save.reset();
    setDeclaration(null);
    setFileError(null);
    if (!picked) return;
    if (picked.size > MAX_BYTES) return setFileError("파일이 너무 큽니다(1 MiB 까지)");
    try {
      const parsed: unknown = JSON.parse(await picked.text());
      if (parsed === null || typeof parsed !== "object" || Array.isArray(parsed)) throw new Error("not an object");
      setDeclaration(parsed as Declaration);
    } catch {
      setFileError("JSON 파일이 아닙니다");
    }
  };

  const paths = Object.entries(save.fieldErrors);
  return (
    <section aria-labelledby={`${fileId}-h`} className="mt-8">
      <h3 id={`${fileId}-h`} className="mb-2 text-lg font-semibold">테마 올리기</h3>
      <div
        className="space-y-1"
        onDragOver={(e) => e.preventDefault()}
        onDrop={(e) => {
          e.preventDefault();
          const dropped = e.dataTransfer.files;
          const picked = dropped[0];
          if (!picked) return;
          if (dropped.length > 1) return setFileError("파일 하나만 놓을 수 있습니다");
          // accept 와 같다 — 확장자만 맞고 type 이 빈 파일도 있다
          if (picked.type !== "application/json" && !picked.name.toLowerCase().endsWith(".json")) return setFileError("JSON 파일만 놓을 수 있습니다");
          if (picked.size > MAX_BYTES) return setFileError("파일이 너무 큽니다(1 MiB 까지)");
          if (file.current) file.current.files = dropped;
          void read(picked);
        }}
      >
        <Label htmlFor={fileId}>선언 파일(.json)</Label>
        <Input
          ref={file}
          id={fileId}
          type="file"
          accept="application/json,.json"
          aria-invalid={fileError ? true : undefined}
          aria-describedby={fileError ? noteId : undefined}
          onChange={(e) => void read(e.target.files?.[0])}
        />
      </div>
      <div aria-live="polite">
        {fileError && <p id={noteId} className="mt-1 text-sm text-destructive">{fileError}</p>}
        {paths.length > 0 && (
          <>
            <p className="mt-2 text-sm text-destructive">선언에 다음 오류가 있습니다</p>
            <ul ref={errors} tabIndex={-1} aria-label="선언 오류" className="list-disc pl-5 text-sm text-destructive outline-none">
              {paths.map(([path, message]) => <li key={path}>{`${path}: ${message}`}</li>)}
            </ul>
          </>
        )}
      </div>
      {declaration && (
        <div className="mt-2 flex flex-wrap gap-2">
          <Button type="button" variant="outline" onClick={() => preview(declaration)}>선언 미리보기</Button>
          <ConfirmButton label="올리기" title="테마를 올릴까요?" description="관리자 비밀번호를 다시 확인한 뒤 올립니다" save={save} values={declaration} />
        </div>
      )}
    </section>
  );
}

/** 줄마다 확인 단추와 useSave 를 따로 둔다(ConfirmButton 하나에 useSave 하나). 422 는 칸이 없어 단추 옆에 보이고 describedBy 로 읽힌다.
 * ponytail: 켜기·삭제가 404·409·422 로 실패해도 목록을 다시 읽지 않는다 — 낡은 행에 오류만 남는다. 낡은 목록 보고가 있으면 실패 때도 invalidate 한다(MenusPage 는 404 에 한다). */
function ActivateButton({ row, changed, focus }: { row: ThemeRow; changed: () => void; focus: () => void }) {
  const note = useId();
  const key = row.key ?? "";
  const save = useSave({
    send: () => api.POST("/api/admin/themes/active", { body: { key } }),
    success: "테마를 켰습니다",
    onSuccess: () => {
      changed();
      focus();
    },
  });
  const error = save.fieldErrors.key;
  return (
    <>
      <ConfirmButton label="켜기" title="테마를 켤까요?" save={save} values={null} describedBy={error ? note : undefined} />
      {error && <p id={note} className="text-sm text-destructive">{error}</p>}
    </>
  );
}

function DeleteButton({ row, changed }: { row: ThemeRow; changed: () => void }) {
  const key = row.key ?? "";
  const save = useSave({
    send: () => api.POST("/api/admin/themes/{key}/delete", { params: { path: { key } } }),
    success: "테마를 지웠습니다",
    onSuccess: changed,
  });
  return <ConfirmButton label="삭제" title="테마를 지울까요?" description={`${row.name}을 지웁니다`} destructive save={save} values={null} />;
}
