import { keepPreviousData, useQuery, useQueryClient } from "@tanstack/react-query";
import { useState } from "react";
import { api } from "@/shared/api/client";
import { LoadError, LoadFailure } from "@/shared/api/load";
import type { components } from "@/shared/api/schema";
import { useSave } from "@/shared/api/useSave";
import { formatSize } from "@/shared/lib/fileSize";
import { useFocusOnMount } from "@/shared/lib/useFocusOnMount";
import { Button } from "@/shared/ui/button";
import { ConfirmButton } from "@/shared/ui/confirm";
import { Label } from "@/shared/ui/label";

type Item = components["schemas"]["AttachmentModItem"];

/**
 * /admin/attachments — 첨부 관리(A-309). 무엇이 보이고 누가 지우는지는 서버가 정한다(조정할 수 있는 게시판만, 숨긴 글의 첨부 포함).
 * 쪽은 화면 상태의 커서 스택이다(A-308 꼴). 이름·제목은 글자로만.
 * 내려받기 링크가 없다(해석 21) — 공개 내려받기는 공개 모드 술어라 숨긴 글의 첨부는 관리자에게도 404 다.
 */
export function AttachmentsModPage() {
  const queries = useQueryClient();
  const [board, setBoard] = useState("");
  const [stack, setStack] = useState<string[]>([]);
  const before = stack.at(-1) ?? "";
  // 쪽을 넘기면 h2 로(M-3) — 누른 단추가 사라질 수 있다
  const heading = useFocusOnMount<HTMLHeadingElement>(before);
  const list = useQuery({
    queryKey: ["admin", "attachments", board, before],
    // 떠나면 지운다 — 로그아웃 뒤 같은 탭의 다른 계정에게 앞 사람의 행이 응답 전에 보이지 않게
    gcTime: 0,
    // 게시판을 바꾸는 동안 고르기 칸이 사라지지 않게(초점)
    placeholderData: keepPreviousData,
    queryFn: async () => {
      const { data, response } = await api.GET("/api/admin/attachments", { params: { query: { board: board || undefined, before: before || undefined } } });
      if (!response.ok || !data) throw new LoadError(response.status);
      return data;
    },
  });
  // 지운 줄이 사라지면 초점이 갈 곳이 없다 — 제목으로
  const deleted = () => {
    heading.current?.focus();
    queries.invalidateQueries({ queryKey: ["admin", "attachments"] });
  };

  const data = list.data;
  return (
    <>
      <h2 ref={heading} tabIndex={-1} className="mb-4 text-xl font-semibold outline-none">첨부 관리</h2>
      {list.isError && <LoadFailure error={list.error} failed="첨부 목록을 불러오지 못했습니다" />}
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
                setStack([]);
              }}
            >
              <option value="">모든 게시판</option>
              {(data.boards ?? []).map((b) => <option key={b.id} value={b.id}>{b.name}</option>)}
            </select>
          </div>
          {(data.items ?? []).length === 0 ? <p>첨부가 없습니다</p> : (
            <ul aria-label="첨부 목록" className="divide-y">
              {(data.items ?? []).map((t) => <Row key={t.id} item={t} onDeleted={deleted} />)}
            </ul>
          )}
          <div className="mt-4 flex flex-wrap gap-2">
            {stack.length > 0 && <Button type="button" variant="outline" onClick={() => setStack(stack.slice(0, -1))}>이전</Button>}
            {data.next && <Button type="button" variant="outline" onClick={() => setStack([...stack, data.next ?? ""])}>다음</Button>}
          </div>
        </>
      )}
    </>
  );
}

/** 첨부 한 줄. API 가 한 id 씩이라 줄마다 확인 단추 하나와 useSave 하나(ConfirmButton). */
function Row({ item, onDeleted }: { item: Item; onDeleted: () => void }) {
  const nameId = `attachment-${item.id}`;
  const remove = useSave({
    send: () => api.POST("/api/admin/attachments/{id}/delete", { params: { path: { id: item.id ?? "" } } }),
    success: "첨부를 지웠습니다",
    onSuccess: onDeleted,
  });
  return (
    <li className="flex flex-wrap items-center gap-x-3 gap-y-1 py-2">
      <span className="min-w-0 font-medium [overflow-wrap:anywhere]">{item.post_title}</span>
      <span id={nameId} className="min-w-0 [overflow-wrap:anywhere]">{item.name}</span>
      <span className="text-sm">{formatSize(item.size ?? 0)}</span>
      <span className="text-sm">{item.created_at && new Date(item.created_at).toLocaleString()}</span>
      <ConfirmButton label="삭제" title="첨부를 지울까요?" description="이 파일을 지웁니다. 되돌릴 수 없습니다" destructive save={remove} values={null} describedBy={nameId} />
    </li>
  );
}
