import { useQueryClient } from "@tanstack/react-query";
import { Link, useNavigate, useParams } from "react-router";
import { useSite } from "@/features/home/useSite";
import { PAGE_TEMPLATES, templateOf } from "@/features/page/pageTemplates";
import { api } from "@/shared/api/client";
import { useSave } from "@/shared/api/useSave";
import { useFocusOnMount } from "@/shared/lib/useFocusOnMount";
import { ConfirmButton } from "@/shared/ui/confirm";
import { NotFound } from "@/shared/ui/NotFound";
import { RichHtml } from "@/shared/ui/RichHtml";
import { useBoard, usePost, validId, validSlug } from "./queries";

/** /board/:slug/:id — 글 보기(P-204). 형식이 틀린 슬러그·id 는 요청하지 않는다. 못 읽는 글은 없는 글과 같은 「찾을 수 없습니다」다. */
export function PostView() {
  const { slug = "", id = "" } = useParams();
  if (!validSlug(slug) || !validId(id)) return <NotFound />;
  return <Post key={`${slug}/${id}`} slug={slug} id={id} />;
}

function Post({ slug, id }: { slug: string; id: string }) {
  const site = useSite();
  const board = useBoard(slug);
  const post = usePost(slug, id);
  const heading = useFocusOnMount<HTMLHeadingElement>(board.data, post.data);
  if (board.data === null || post.data === null) return <NotFound />;
  // 고정 문구만 — 요청 경로·서버 오류를 되비추지 않는다(NFR-210)
  if (board.isError || post.isError) return <main className="mx-auto max-w-lg p-6"><p role="alert">글을 불러오지 못했습니다</p></main>;
  if (!board.data || !post.data) return null;
  const p = post.data;
  const title = p.title ?? "";
  return (
    <main className={PAGE_TEMPLATES[templateOf(board.data.skin)].main}>
      <title>{site.data ? `${title} – ${site.data.name}` : title}</title>
      <h1 ref={heading} tabIndex={-1} className="mb-2 text-2xl font-semibold outline-none [overflow-wrap:anywhere]">{title}</h1>
      <div className="mb-4 flex flex-wrap gap-x-3 text-sm [overflow-wrap:anywhere]">
        <span className="min-w-0">{p.author_name ?? "이름 없음"}</span>
        <span>{p.created_at && new Date(p.created_at).toLocaleString()}</span>
        <span>조회 {p.view_count}</span>
        {p.secret && <span>비밀글</span>}
      </div>
      {/* 서버가 정화한 본문을 페이지와 같은 렌더러로 — DOMPurify 를 한 번 더 지난다 */}
      <RichHtml html={p.body_html ?? ""} />
      <div className="mt-6 flex flex-wrap items-start gap-2">
        <Link to={`/board/${slug}`} className="underline">목록</Link>
        {p.can?.edit === true && (
          <>
            <Link to={`/board/${slug}/${id}/edit`} className="underline">수정</Link>
            <DeleteButton slug={slug} id={id} />
          </>
        )}
      </div>
    </main>
  );
}

function DeleteButton({ slug, id }: { slug: string; id: string }) {
  const navigate = useNavigate();
  const queries = useQueryClient();
  const save = useSave({
    send: () => api.POST("/api/boards/{slug}/posts/{id}/delete", { params: { path: { slug, id } } }),
    success: "글을 지웠습니다",
    noticePath: () => `/board/${slug}`,
    onSuccess: () => {
      // 목록만 지운다 — 떠 있는 이 글을 다시 읽으면 404 로 「찾을 수 없습니다」가 깜빡인다
      queries.removeQueries({ queryKey: ["boards", slug, "posts"] });
      navigate(`/board/${slug}`);
    },
  });
  return <ConfirmButton label="삭제" title="글을 지울까요?" description="이 글을 지웁니다. 되돌릴 수 없습니다" destructive save={save} values={null} />;
}
