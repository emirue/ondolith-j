import { useQuery, useQueryClient } from "@tanstack/react-query";
import { useId, useState } from "react";
import { ConfirmButton, SaveAlert, request, useSave } from "@/extension/api";
import { LoadError, LoadFailure } from "@/shared/api/load";

type Note = { id: number; body: string };

/**
 * 시험용 사이트 관리자 화면(사이트 확장 스펙 PR2) — 고정물 ExampleAdminController(/api/admin/site/notes)를 부른다. 사이트 화면이 쓰는 길을 보이려는 예제라
 * 요청·저장은 @/extension/api 만 쓴다. 읽기 실패 안내(LoadFailure)는 코어 것을 빌렸다 — 사이트는 스스로 그린다(약속 밖).
 */
export function NotesPage() {
  const field = useId();
  const [body, setBody] = useState("");
  const queries = useQueryClient();
  const notes = useQuery({
    queryKey: ["site", "notes"],
    gcTime: 0,
    queryFn: async () => {
      const { data, response } = await request<{ notes: Note[] }>("get", "/api/admin/site/notes");
      if (!response.ok || !data) throw new LoadError(response.status);
      return data.notes;
    },
  });
  const save = useSave({
    send: (v: { body: string }) => request("post", "/api/admin/site/notes", v),
    success: "메모를 저장했습니다",
    onSuccess: () => {
      setBody("");
      void queries.invalidateQueries({ queryKey: ["site", "notes"] });
    },
  });
  return (
    <>
      <h2 className="mb-4 text-xl font-semibold">메모</h2>
      {notes.isError && <LoadFailure error={notes.error} failed="메모를 불러오지 못했습니다" />}
      {notes.data && (
        <>
          <ul aria-label="메모 목록" className="mb-4 list-disc pl-5">
            {notes.data.map((n) => <li key={n.id}>{n.body}</li>)}
          </ul>
          <form
            onSubmit={(e) => {
              e.preventDefault();
              save.save({ body });
            }}
            className="space-y-2"
          >
            <label htmlFor={field} className="block">메모</label>
            <textarea id={field} value={body} onChange={(e) => setBody(e.target.value)} className="w-full rounded-md border p-2" />
            <SaveAlert failure={save.failure} />
            <ConfirmButton label="메모 저장" title="메모 저장" submit save={save} />
          </form>
        </>
      )}
    </>
  );
}
