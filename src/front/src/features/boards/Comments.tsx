import { useQueryClient } from "@tanstack/react-query";
import { lazy, Suspense, useId, useRef, useState, type ComponentType, type RefObject } from "react";
import { Link, useLocation } from "react-router";
import { useMe } from "@/features/auth/useMe";
import { api } from "@/shared/api/client";
import type { components } from "@/shared/api/schema";
import { SaveAlert, useSave, type Save } from "@/shared/api/useSave";
import { Button } from "@/shared/ui/button";
import { Honeypot, trapped } from "@/shared/ui/Honeypot";
import { Turnstile, verified, type Human } from "@/shared/ui/Turnstile";
import { Label } from "@/shared/ui/label";
import { useComments } from "./queries";

type Item = components["schemas"]["CommentItem"];
/** 그 자리 폼 — 답글은 부모, 수정은 그 댓글의 id. 저장·취소 뒤 초점은 둘 다 그 id 의 li 다(P2D-11) */
type Open = { kind: "reply" | "edit"; id: string };

// 삭제 확인 대화상자(Radix AlertDialog)는 작성자에게만 보이는 단추라 공개 묶음에 싣지 않는다. chunk 를 못 받으면 단추만 없다(2-B M-3)
const DeleteButton = lazy<ComponentType<{ commentId: string; onDone: () => void }>>(() => import("./DeleteCommentButton").catch(() => ({ default: () => null })));

const focusComment = (id: string) => document.getElementById(`comment-${id}`)?.focus();

/**
 * 글 보기 아래의 댓글(P-208~210). 본문·이름은 글자로만 그린다(스펙 5.4 표시). 판정은 서버다(can.comment·can.edit).
 * 404(못 읽게 된 글)면 아무것도 그리지 않는다. 글 GET 은 다시 읽지 않는다 — 조회수가 오르고 초점이 제목으로 간다.
 */
export function Comments({ slug, id, board }: { slug: string; id: string; board: components["schemas"]["PublicBoard"] }) {
  const comments = useComments(slug, id);
  const user = useMe().data?.user;
  const location = useLocation();
  const queries = useQueryClient();
  const heading = useId();
  const [draft, setDraft] = useState("");
  const [open, setOpen] = useState<Open | null>(null);
  const [text, setText] = useState("");
  const draftRef = useRef<HTMLTextAreaElement>(null);
  const textRef = useRef<HTMLTextAreaElement>(null);
  // 숨은 칸은 작성 API 에만(작성·답글). 수정 API(CommentBody)는 받지 않는다
  const createTrap = useRef<HTMLInputElement>(null);
  const replyTrap = useRef<HTMLInputElement>(null);
  // Turnstile 도 작성 API 에만(6-G). 토큰은 1회용이라 보낸 뒤마다 새로 고친다
  const createHuman = useRef<Human>(null);
  const replyHuman = useRef<Human>(null);

  const reload = () => {
    queries.invalidateQueries({ queryKey: ["boards", slug, "post", id, "comments"] });
    queries.invalidateQueries({ queryKey: ["boards", slug, "posts"] });
  };
  const start = (next: Open, initial: string) => {
    inline.reset();
    setText(initial);
    setOpen(next);
  };
  const close = (target: string) => {
    setOpen(null);
    focusComment(target);
  };

  const create = useSave({
    send: (body: string) =>
      api.POST("/api/boards/{slug}/posts/{id}/comments", { params: { path: { slug, id } }, body: { body, ...trapped(createTrap), ...verified(createHuman) } })
        .finally(() => createHuman.current?.reset()),
    success: "댓글을 등록했습니다",
    onSuccess: () => {
      setDraft("");
      reload();
    },
    focus: () => draftRef.current?.focus(),
  });
  // 그 자리 폼은 한 번에 하나라 하나를 같이 쓴다. 알림은 구역 머리에 둔다 — 404 로 그 줄이 목록에서 빠져도 남게
  const inline = useSave<Open & { body: string }>({
    send: async ({ kind, id: target, body }) => {
      const r = kind === "edit"
        ? await api.POST("/api/comments/{id}", { params: { path: { id: target } }, body: { body } })
        : await api.POST("/api/boards/{slug}/posts/{id}/comments", { params: { path: { slug, id } }, body: { body, parent_id: target, ...trapped(replyTrap), ...verified(replyHuman) } })
          .finally(() => replyHuman.current?.reset());
      // 연 사이에 지워지거나 숨겨졌다(Review Focus 5) — 서버 문구를 보이고 목록을 다시 읽는다
      if (r.response.status === 404) reload();
      return r;
    },
    success: open?.kind === "edit" ? "댓글을 고쳤습니다" : "댓글을 등록했습니다",
    onSuccess: () => {
      if (open) close(open.id);
      reload();
    },
    focus: () => textRef.current?.focus(),
  });

  if (comments.data === null) return null;
  // 고정 문구만 — 서버 오류를 되비추지 않는다(NFR-210)
  if (!comments.data) return comments.isError ? <p role="alert" className="mt-8">댓글을 불러오지 못했습니다</p> : null;
  const items = comments.data.items ?? [];
  const canComment = board.can?.comment === true;

  const form = (o: Open) => (
    <CommentForm
      key={`${o.kind}-${o.id}`}
      label={o.kind === "edit" ? "댓글 수정" : "답글"}
      submit={o.kind === "edit" ? "저장" : "등록"}
      value={text}
      onChange={setText}
      onSubmit={() => inline.save({ ...o, body: text })}
      onCancel={() => close(o.id)}
      save={inline}
      inputRef={textRef}
      trap={o.kind === "reply" ? replyTrap : undefined}
      human={o.kind === "reply" ? replyHuman : undefined}
    />
  );

  // 답글은 한 단계다(서버가 최상위에만 받는다). 부모가 최상위가 아닌 행은 그리지 않는다 — 들여쓰기가 ml-4 하나라 320px 에서 넘치지 않는다
  const row = (c: Item, top: boolean) => {
    const cid = c.id ?? "";
    const replies = top ? items.filter((r) => r.parent_id === cid) : [];
    return (
      <li key={cid} id={`comment-${cid}`} tabIndex={-1} className="min-w-0 py-2">
        {c.deleted ? (
          <p className="text-sm">삭제된 댓글입니다</p>
        ) : (
          <>
            <div className="flex flex-wrap gap-x-3 text-sm [overflow-wrap:anywhere]">
              <span className="min-w-0 font-medium">{c.author_name ?? "이름 없음"}</span>
              <span>{c.created_at && new Date(c.created_at).toLocaleString()}</span>
            </div>
            {open?.kind === "edit" && open.id === cid ? form(open) : (
              <>
                <p className="whitespace-pre-wrap [overflow-wrap:anywhere]">{c.body}</p>
                <div className="mt-1 flex flex-wrap gap-2">
                  {top && canComment && <Button type="button" variant="outline" onClick={() => start({ kind: "reply", id: cid }, "")}>답글</Button>}
                  {c.can?.edit === true && (
                    <>
                      <Button type="button" variant="outline" onClick={() => start({ kind: "edit", id: cid }, c.body ?? "")}>수정</Button>
                      <Suspense fallback={null}><DeleteButton commentId={cid} onDone={reload} /></Suspense>
                    </>
                  )}
                </div>
              </>
            )}
            {open?.kind === "reply" && open.id === cid && form(open)}
          </>
        )}
        {replies.length > 0 && <ul className="ml-4 mt-2 border-l pl-3">{replies.map((r) => row(r, false))}</ul>}
      </li>
    );
  };

  return (
    <section aria-labelledby={heading} className="mt-8">
      <h2 id={heading} className="mb-2 text-xl font-semibold">댓글</h2>
      <SaveAlert failure={inline.failure} focus />
      {items.length === 0 ? <p>댓글이 없습니다</p> : <ul className="divide-y">{items.filter((c) => c.parent_id == null).map((c) => row(c, true))}</ul>}
      {canComment ? (
        <>
          <SaveAlert failure={create.failure} />
          <CommentForm label="댓글" submit="등록" value={draft} onChange={setDraft} onSubmit={() => create.save(draft)} save={create} inputRef={draftRef} trap={createTrap} human={createHuman} />
        </>
      ) : (
        <p className="mt-4 text-sm">
          {board.allow_comments === false ? "댓글을 받지 않는 게시판입니다" : !user ? (
            <>
              로그인하면 댓글을 쓸 수 있습니다{" "}
              <Link to={`/login?next=${encodeURIComponent(location.pathname + location.search)}`} className="underline">로그인</Link>
            </>
          ) : "댓글을 쓸 수 없습니다"}
        </p>
      )}
    </section>
  );
}

/** 작성·답글·수정이 같이 쓰는 폼. 길이는 서버가 코드 포인트로 판정한다 — maxLength 를 두지 않는다(브라우저는 UTF-16 으로 센다). */
function CommentForm({ label, submit, value, onChange, onSubmit, onCancel, save, inputRef, trap, human }: {
  label: string;
  submit: string;
  value: string;
  onChange: (v: string) => void;
  onSubmit: () => void;
  onCancel?: () => void;
  save: Pick<Save<unknown>, "fieldErrors" | "pending">;
  inputRef: RefObject<HTMLTextAreaElement | null>;
  trap?: RefObject<HTMLInputElement | null>;
  human?: RefObject<Human | null>;
}) {
  const id = useId();
  const error = save.fieldErrors.body ?? save.fieldErrors.parent_id;
  return (
    <form
      noValidate
      className="mt-2 space-y-2"
      onSubmit={(e) => {
        e.preventDefault();
        onSubmit();
      }}
    >
      <Label htmlFor={id}>{label}</Label>
      <textarea
        ref={inputRef}
        id={id}
        rows={3}
        value={value}
        // 「답글」·「수정」을 누르면 연 칸으로 간다
        autoFocus={onCancel !== undefined}
        onChange={(e) => onChange(e.target.value)}
        aria-invalid={error ? true : undefined}
        aria-describedby={error ? `${id}-error` : undefined}
        className="block w-full min-w-0 rounded-lg border border-input bg-transparent px-2.5 py-1.5 text-base md:text-sm"
      />
      {error && <p id={`${id}-error`} className="text-sm text-destructive">{error}</p>}
      {trap && <Honeypot inputRef={trap} />}
      {human && <Turnstile handle={human} />}
      <div className="flex flex-wrap gap-2">
        <Button type="submit" aria-disabled={save.pending || undefined}>{save.pending ? "처리 중…" : submit}</Button>
        {onCancel && <Button type="button" variant="outline" onClick={onCancel}>취소</Button>}
      </div>
    </form>
  );
}
