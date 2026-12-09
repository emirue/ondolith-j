import { keepPreviousData, useQuery, useQueryClient } from "@tanstack/react-query";
import { useId, useRef, useState } from "react";
import { api } from "@/shared/api/client";
import { LoadError, LoadFailure } from "@/shared/api/load";
import { SaveAlert, useSave } from "@/shared/api/useSave";
import { useFocusOnMount } from "@/shared/lib/useFocusOnMount";
import { Button } from "@/shared/ui/button";
import { ConfirmButton } from "@/shared/ui/confirm";
import { Label } from "@/shared/ui/label";

/**
 * /admin/comments — 댓글 관리(A-308). 무엇이 보이고 누가 지우는지는 서버가 정한다(조정할 수 있는 게시판만, 숨긴 글의 댓글 포함).
 * 툼스톤도 작성자를 보인다(분쟁 근거 — 해석 14). 본문은 글자로만.
 * 쪽은 화면 상태의 커서 스택이다 — 새로 고치면 첫 쪽(해석 22). 게시판·쪽을 바꾸면 고름을 비운다(보이지 않는 줄을 지우지 않게).
 */
export function CommentsModPage() {
  const queries = useQueryClient();
  const [board, setBoard] = useState("");
  const [stack, setStack] = useState<string[]>([]);
  const [selected, setSelected] = useState<string[]>([]);
  const [editing, setEditing] = useState<string | null>(null);
  const [text, setText] = useState("");
  const textRef = useRef<HTMLTextAreaElement>(null);
  const fieldId = useId();
  const before = stack.at(-1) ?? "";
  // 쪽을 넘기면 h2 로(M-3) — 누른 단추가 사라질 수 있다
  const heading = useFocusOnMount<HTMLHeadingElement>(before);
  const list = useQuery({
    queryKey: ["admin", "comments", board, before],
    // 떠나면 지운다 — 로그아웃 뒤 같은 탭의 다른 계정에게 앞 사람의 행이 응답 전에 보이지 않게
    gcTime: 0,
    // 게시판을 바꾸는 동안 고르기 칸이 사라지지 않게(초점)
    placeholderData: keepPreviousData,
    queryFn: async () => {
      const { data, response } = await api.GET("/api/admin/comments", { params: { query: { board: board || undefined, before: before || undefined } } });
      if (!response.ok || !data) throw new LoadError(response.status);
      return data;
    },
  });
  const reload = () => queries.invalidateQueries({ queryKey: ["admin", "comments"] });
  const go = (next: string[]) => {
    setStack(next);
    setSelected([]);
    setEditing(null);
  };
  // 확인 단추 하나에 useSave 하나(ConfirmButton)
  const remove = useSave({
    send: (ids: string[]) => api.POST("/api/admin/comments/delete", { body: { ids } }),
    success: "댓글을 지웠습니다",
    onSuccess: () => {
      setSelected([]);
      heading.current?.focus();
      reload();
    },
  });
  const edit = useSave({
    send: ({ id, body }: { id: string; body: string }) => api.POST("/api/admin/comments/{id}", { params: { path: { id } }, body: { body } }),
    success: "댓글을 고쳤습니다",
    onSuccess: () => {
      setEditing(null);
      reload();
    },
    focus: () => textRef.current?.focus(),
  });

  const data = list.data;
  // 지금 화면에 있는 줄만 고른 것으로 친다 — 다시 읽은 목록에서 밀려 나간 줄은 개수에도 전송에도 넣지 않는다(화면에 없는 댓글이 함께 지워지지 않게)
  const shown = new Set((data?.items ?? []).map((c) => c.id ?? ""));
  const picked = selected.filter((id) => shown.has(id));
  const error = edit.fieldErrors.body;
  return (
    <>
      <h2 ref={heading} tabIndex={-1} className="mb-4 text-xl font-semibold outline-none">댓글 관리</h2>
      {list.isError && <LoadFailure error={list.error} failed="댓글 목록을 불러오지 못했습니다" />}
      {data && (
        <>
          <div className="mb-4 space-y-1">
            <Label htmlFor="board">게시판</Label>
            <select
              id="board"
              className="h-8 w-full max-w-full rounded-lg border border-input bg-transparent px-2.5 text-base md:text-sm"
              value={board}
              onChange={(e) => {
                setBoard(e.target.value);
                go([]);
              }}
            >
              <option value="">모든 게시판</option>
              {(data.boards ?? []).map((b) => <option key={b.id} value={b.id}>{b.name}</option>)}
            </select>
          </div>
          {(data.items ?? []).length === 0 ? <p>댓글이 없습니다</p> : (
            <ul aria-label="댓글 목록" className="divide-y">
              {(data.items ?? []).map((c) => {
                const cid = c.id ?? "";
                const author = c.author_name ?? "이름 없음";
                return (
                  <li key={cid} className="flex flex-wrap items-center gap-x-3 gap-y-1 py-2">
                    <input
                      type="checkbox"
                      aria-label={`${author} 댓글 고르기`}
                      checked={selected.includes(cid)}
                      onChange={() => setSelected((s) => (s.includes(cid) ? s.filter((x) => x !== cid) : [...s, cid]))}
                    />
                    <span className="min-w-0 font-medium [overflow-wrap:anywhere]">{c.post_title}</span>
                    <span className="min-w-0 text-sm [overflow-wrap:anywhere]">{author}</span>
                    <span className="text-sm">{c.created_at && new Date(c.created_at).toLocaleString()}</span>
                    {c.deleted ? <span className="w-full text-sm">삭제됨</span> : editing === cid ? (
                      <form
                        noValidate
                        className="w-full space-y-2"
                        onSubmit={(e) => {
                          e.preventDefault();
                          edit.save({ id: cid, body: text });
                        }}
                      >
                        <SaveAlert failure={edit.failure} />
                        <Label htmlFor={fieldId}>댓글 수정</Label>
                        <textarea
                          ref={textRef}
                          id={fieldId}
                          rows={3}
                          value={text}
                          autoFocus
                          onChange={(e) => setText(e.target.value)}
                          aria-invalid={error ? true : undefined}
                          aria-describedby={error ? `${fieldId}-error` : undefined}
                          className="block w-full min-w-0 rounded-lg border border-input bg-transparent px-2.5 py-1.5 text-base md:text-sm"
                        />
                        {error && <p id={`${fieldId}-error`} className="text-sm text-destructive">{error}</p>}
                        <div className="flex flex-wrap gap-2">
                          <Button type="submit" aria-disabled={edit.pending || undefined}>{edit.pending ? "처리 중…" : "저장"}</Button>
                          <Button type="button" variant="outline" onClick={() => setEditing(null)}>취소</Button>
                        </div>
                      </form>
                    ) : (
                      <>
                        <p className="w-full whitespace-pre-wrap [overflow-wrap:anywhere]">{c.body}</p>
                        <Button
                          type="button"
                          variant="outline"
                          onClick={() => {
                            edit.reset();
                            setText(c.body ?? "");
                            setEditing(cid);
                          }}
                        >
                          수정
                        </Button>
                      </>
                    )}
                  </li>
                );
              })}
            </ul>
          )}
          {/* 고르지 않으면 단추가 없다 — 빈 ids 는 422 이고 확인 대화상자가 닫히지 않는다 */}
          {picked.length > 0 && (
            <div className="mt-4">
              <ConfirmButton
                label="선택 삭제"
                title="댓글을 지울까요?"
                description={`고른 댓글 ${picked.length}개를 지웁니다. 답글이 달린 댓글은 내용만 지워집니다`}
                destructive
                save={remove}
                values={picked}
              />
            </div>
          )}
          <div className="mt-4 flex flex-wrap gap-2">
            {stack.length > 0 && <Button type="button" variant="outline" onClick={() => go(stack.slice(0, -1))}>이전</Button>}
            {data.next && <Button type="button" variant="outline" onClick={() => go([...stack, data.next ?? ""])}>다음</Button>}
          </div>
        </>
      )}
    </>
  );
}
