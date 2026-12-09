import { Fragment, lazy, Suspense } from "react";
import { Link, useParams } from "react-router";
import { useSite } from "@/features/home/useSite";
import { PAGE_TEMPLATES, templateOf } from "@/features/page/pageTemplates";
import { formatSize } from "@/shared/lib/fileSize";
import { useFocusOnMount } from "@/shared/lib/useFocusOnMount";
import { CustomFieldValue, filledFields } from "@/shared/ui/CustomFieldValue";
import { NotFound } from "@/shared/ui/NotFound";
import { RichHtml } from "@/shared/ui/RichHtml";
import { Comments } from "./Comments";
import { useBoard, usePost, validId, validSlug } from "./queries";

// 삭제 확인 대화상자(Radix AlertDialog)는 작성자에게만 보이는 단추라 공개 묶음에 싣지 않는다 — 별도 chunk 로 뗀다
const DeleteButton = lazy(() => import("./DeletePostButton"));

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
  const shown = filledFields(board.data.fields, p.custom_fields);
  // 서버 꼴(소문자 UUID) id 의 줄만 — 내려받기 주소는 그 id 로만 만든다(해석 19)
  const files = (p.attachments ?? []).filter((a) => validId(a.id ?? ""));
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
      {/* 지금 정의된 필드의 값만, 정의 순서로(S-26). 라벨 열은 12rem 까지 — 공백 없는 긴 라벨이 넓은 화면에서 넘치지 않게 */}
      {shown.length > 0 && (
        <dl className="mb-4 grid gap-x-4 gap-y-1 sm:grid-cols-[fit-content(12rem)_minmax(0,1fr)] [overflow-wrap:anywhere]">
          {shown.map(([f, v]) => (
            <Fragment key={f.key}>
              <dt className="font-medium">{f.label}</dt>
              <dd><CustomFieldValue type={f.type} value={v} /></dd>
            </Fragment>
          ))}
        </dl>
      )}
      {/* 서버가 정화한 본문을 페이지와 같은 렌더러로 — DOMPurify 를 한 번 더 지난다 */}
      <RichHtml html={p.body_html ?? ""} />
      {files.length > 0 && (
        <section aria-labelledby="attachments-heading" className="mt-6">
          <h2 id="attachments-heading" className="mb-2 text-lg font-semibold">첨부 파일</h2>
          <ul className="space-y-1">
            {files.map((a) => (
              <li key={a.id} className="flex flex-wrap items-baseline gap-x-2">
                {/* 받기는 서버가 attachment 로 준다. 이름은 글자로만 */}
                <a href={`/api/attachments/${a.id}`} download className="min-w-0 underline [overflow-wrap:anywhere]">{a.name}</a>
                <span className="text-sm">{formatSize(a.size ?? 0)}</span>
              </li>
            ))}
          </ul>
        </section>
      )}
      <div className="mt-6 flex flex-wrap items-start gap-2">
        <Link to={`/board/${slug}`} className="underline">목록</Link>
        {p.can?.edit === true && (
          <>
            <Link to={`/board/${slug}/${id}/edit`} className="underline">수정</Link>
            <Suspense fallback={null}><DeleteButton slug={slug} id={id} /></Suspense>
          </>
        )}
      </div>
      <Comments slug={slug} id={id} board={board.data} />
    </main>
  );
}
