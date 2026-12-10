import { keepPreviousData, useQuery, useQueryClient } from "@tanstack/react-query";
import { useState } from "react";
import { api } from "@/shared/api/client";
import { LoadError, LoadFailure } from "@/shared/api/load";
import type { components } from "@/shared/api/schema";
import { useSave } from "@/shared/api/useSave";
import { useFocusOnMount } from "@/shared/lib/useFocusOnMount";
import { Button } from "@/shared/ui/button";
import { ConfirmButton } from "@/shared/ui/confirm";
import { Label } from "@/shared/ui/label";

type Body = components["schemas"]["PostAction"];

const ACTIONS = [
  ["hide", "숨기기", "글을 숨겼습니다"],
  ["show", "보이기", "글을 보이게 했습니다"],
  ["pin", "고정", "글을 고정했습니다"],
  ["unpin", "고정 풀기", "고정을 풀었습니다"],
] as const;

/** 동작 단추 하나 — 확인 단추 하나에 useSave 하나(ConfirmButton). ask 면 묻고 보낸다. */
function Act({ label, success, body, done, ask }: { label: string; success: string; body: Body; done: () => void; ask?: { title: string; description: string } }) {
  const save = useSave({ send: (b: Body) => api.POST("/api/admin/posts/action", { body: b }), success, onSuccess: done });
  return ask
    ? <ConfirmButton label={label} title={ask.title} description={ask.description} destructive save={save} values={body} />
    : <ConfirmButton label={label} title={label} save={save} values={body} />;
}

/**
 * /admin/posts — 글 관리(A-307). 무엇이 보이고 누가 조정하는지는 서버가 정한다(조정할 수 있는 게시판만, 숨긴 글 포함).
 * 쪽은 화면 상태의 커서 스택이다(A-308 꼴). 제목·이름은 글자로만. 공개 글 링크가 없다 — 응답에 슬러그가 없고 숨긴 글은 공개 경로에서 404 다.
 */
export function PostsModPage() {
  const queries = useQueryClient();
  const [board, setBoard] = useState("");
  const [stack, setStack] = useState<string[]>([]);
  const [selected, setSelected] = useState<string[]>([]);
  const [target, setTarget] = useState("");
  const before = stack.at(-1) ?? "";
  // 쪽을 넘기면 h2 로(M-3) — 누른 단추가 사라질 수 있다
  const heading = useFocusOnMount<HTMLHeadingElement>(before);
  const list = useQuery({
    queryKey: ["admin", "posts", board, before],
    // 떠나면 지운다 — 로그아웃 뒤 같은 탭의 다른 계정에게 앞 사람의 행이 응답 전에 보이지 않게
    gcTime: 0,
    // 게시판을 바꾸는 동안 고르기 칸이 사라지지 않게(초점)
    placeholderData: keepPreviousData,
    queryFn: async () => {
      const { data, response } = await api.GET("/api/admin/posts", { params: { query: { board: board || undefined, before: before || undefined } } });
      if (!response.ok || !data) throw new LoadError(response.status);
      return data;
    },
  });
  const go = (next: string[]) => {
    setStack(next);
    setSelected([]);
  };
  // 성공한 줄이 사라지거나 바뀐다 — 고름을 비우고 제목으로 초점을 옮긴 뒤 다시 읽는다
  const done = () => {
    setSelected([]);
    setTarget("");
    heading.current?.focus();
    queries.invalidateQueries({ queryKey: ["admin", "posts"] });
  };

  const data = list.data;
  const boards = data?.boards ?? [];
  const names = new Map(boards.map((b) => [b.id, b.name]));
  // 지금 화면에 있는 줄만 고른 것으로 친다 — 다시 읽은 목록에서 빠진 글은 개수에도 전송에도 넣지 않는다(2-D A-308 화면 교훈)
  const shown = new Set((data?.items ?? []).map((p) => p.id ?? ""));
  const picked = selected.filter((id) => shown.has(id));
  // 옮길 게시판도 지금 응답의 boards 에 있는 것만 — 다시 읽은 목록에서 빠지면 고르지 않은 것이다
  const moveTo = boards.some((b) => b.id === target) ? target : "";
  return (
    <>
      <h2 ref={heading} tabIndex={-1} className="mb-4 text-xl font-semibold outline-none">글 관리</h2>
      {list.isError && <LoadFailure error={list.error} failed="글 목록을 불러오지 못했습니다" />}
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
              {boards.map((b) => <option key={b.id} value={b.id}>{b.name}</option>)}
            </select>
          </div>
          {(data.items ?? []).length === 0 ? <p>글이 없습니다</p> : (
            <ul aria-label="글 목록" className="divide-y">
              {(data.items ?? []).map((p) => {
                const pid = p.id ?? "";
                return (
                  <li key={pid} className="flex flex-wrap items-center gap-x-3 gap-y-1 py-2">
                    <input
                      type="checkbox"
                      aria-label={`${p.title} 글 고르기`}
                      checked={selected.includes(pid)}
                      onChange={() => setSelected((s) => (s.includes(pid) ? s.filter((x) => x !== pid) : [...s, pid]))}
                    />
                    <span className="min-w-0 text-sm [overflow-wrap:anywhere]">{names.get(p.board_id) ?? ""}</span>
                    <span className="min-w-0 font-medium [overflow-wrap:anywhere]">{p.title}</span>
                    <span className="min-w-0 text-sm [overflow-wrap:anywhere]">{p.author_name ?? "이름 없음"}</span>
                    <span className="text-sm">{p.status === "hidden" ? "숨김" : "게시됨"}</span>
                    {p.pinned && <span className="text-sm">공지</span>}
                    {p.secret && <span className="text-sm">비밀글</span>}
                    <span className="text-sm">{p.created_at && new Date(p.created_at).toLocaleString()}</span>
                  </li>
                );
              })}
            </ul>
          )}
          {/* 고르지 않으면 단추가 없다 — 빈 ids 는 422 다 */}
          {picked.length > 0 && (
            <div className="mt-4 space-y-2">
              <div className="flex flex-wrap gap-2">
                {ACTIONS.map(([action, label, success]) => <Act key={action} label={label} success={success} body={{ ids: picked, action }} done={done} />)}
                <Act
                  label="삭제"
                  success="글을 지웠습니다"
                  body={{ ids: picked, action: "delete" }}
                  done={done}
                  ask={{ title: "글을 지울까요?", description: `고른 글 ${picked.length}개와 그 댓글·첨부 파일이 함께 지워집니다` }}
                />
              </div>
              <div className="flex flex-wrap items-center gap-2">
                <Label htmlFor="move-to">옮길 게시판</Label>
                <select
                  id="move-to"
                  className="h-8 max-w-full rounded-lg border border-input bg-transparent px-2.5 text-base md:text-sm"
                  value={moveTo}
                  onChange={(e) => setTarget(e.target.value)}
                >
                  <option value="">고르세요</option>
                  {boards.map((b) => <option key={b.id} value={b.id}>{b.name}</option>)}
                </select>
                {moveTo && <Act label="옮기기" success="글을 옮겼습니다" body={{ ids: picked, action: "move", target_board_id: moveTo }} done={done} />}
              </div>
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
