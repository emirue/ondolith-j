import type { ReactNode } from "react";
import { Link, useParams, useSearchParams } from "react-router";
import { useSite } from "@/features/home/useSite";
import { PAGE_TEMPLATES, templateOf } from "@/features/page/pageTemplates";
import { useFocusOnMount } from "@/shared/lib/useFocusOnMount";
import { Button } from "@/shared/ui/button";
import { CustomFieldValue, filledFields } from "@/shared/ui/CustomFieldValue";
import { Input } from "@/shared/ui/input";
import { Label } from "@/shared/ui/label";
import type { components } from "@/shared/api/schema";
import { NotFound } from "@/shared/ui/NotFound";
import { Pagination } from "./Pagination";
import { useBoard, usePosts, validSlug } from "./queries";

const SORTS = [["latest", "최신순"], ["views", "조회순"], ["title", "제목순"]] as const;
// 넓은 화면은 표처럼 칸을 맞추고(제목 열은 minmax(0,…) — 긴 제목이 다른 열을 밀지 않게), 좁으면 줄을 묶는다(해석 22)
const GRID = "sm:grid sm:grid-cols-[minmax(0,1fr)_8rem_7rem_4rem] sm:gap-x-4";
// 서버가 내는 썸네일 꼴(GET /api/media/{id}/thumb)만 그린다 — 다른 꼴이면 그림 없는 카드(목록이 다른 주소를 요청하지 않게)
const THUMB = /^\/api\/media\/[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\/thumb$/;

type Item = components["schemas"]["PostItem"];
type Def = components["schemas"]["PublicField"];

/** 제목 덩어리: 공지, 제목 링크, 비밀글, 「댓글 N」, 「첨부」, 목록 표시 필드. 목록 줄과 갤러리 카드가 함께 쓴다 — 카드는 링크 안에 썸네일을 넣는다. */
function TitleBlock({ slug, p, listed, thumb }: { slug: string; p: Item; listed: Def[]; thumb?: ReactNode }) {
  const shown = filledFields(listed, p.fields);
  return (
    <>
      <span className="sr-only">제목 </span>
      {p.pinned && <span className="mr-2 text-sm font-semibold">공지</span>}
      <Link to={`/board/${slug}/${p.id}`} className={`underline [overflow-wrap:anywhere]${thumb ? " block" : ""}`}>{thumb}{p.title}</Link>
      {p.secret && <span className="ml-2 text-sm">비밀글</span>}
      {(p.comment_count ?? 0) > 0 && <span className="ml-2 text-sm">댓글 {p.comment_count}</span>}
      {p.has_attachments && <span className="ml-2 text-sm">첨부</span>}
      {/* 목록 표시 필드는 열이 아니라 제목 아래 「라벨 값」 줄이다(2-C 해석 14). 값이 없으면 줄도 없다 */}
      {shown.length > 0 && (
        <span className="mt-1 flex flex-wrap gap-x-3 text-sm [overflow-wrap:anywhere]">
          {shown.map(([f, v]) => <span key={f.key} className="min-w-0"><span className="font-medium">{f.label}</span> <CustomFieldValue type={f.type} value={v} /></span>)}
        </span>
      )}
    </>
  );
}

/** 갤러리 카드의 그림 자리. 표지가 없거나(썸네일 없는 옛 사진 포함) 서버 꼴이 아니면 같은 틀의 빈 칸 — 제목이 링크 안 글자라 alt 는 비운다(해석 19). */
function Thumb({ cover }: { cover?: string | null }) {
  if (cover && THUMB.test(cover)) return <img src={cover} alt="" loading="lazy" className="mb-1 aspect-[4/3] w-full rounded-md object-cover" />;
  return <span aria-hidden="true" className="mb-1 block aspect-[4/3] w-full rounded-md bg-muted" />;
}

/** /board/:slug — 게시판 글 목록(P-203). 형식이 틀린 슬러그는 요청하지 않는다. */
export function BoardListPage() {
  const { slug = "" } = useParams();
  if (!validSlug(slug)) return <NotFound />;
  return <BoardList key={slug} slug={slug} />;
}

function BoardList({ slug }: { slug: string }) {
  const [params, setParams] = useSearchParams();
  const page = params.get("page");
  const sort = params.get("sort");
  const q = params.get("q");
  const site = useSite();
  const board = useBoard(slug);
  const posts = usePosts(slug, page, sort, q);
  // 정렬은 넣지 않는다 — 고르는 동안(화살표마다 change) 초점이 h1 로 빠지지 않게
  const heading = useFocusOnMount<HTMLHeadingElement>(board.data, page);
  if (board.data === null || posts.data === null) return <NotFound />;
  // 고정 문구만 — 요청 경로·서버 오류를 되비추지 않는다(NFR-210)
  if (board.isError || posts.isError) return <main className="mx-auto max-w-lg p-6"><p role="alert">게시판을 불러오지 못했습니다</p></main>;
  if (!board.data) return null;
  const name = board.data.name ?? "";
  const list = posts.data;
  const items = list?.items ?? [];
  const listed = (board.data.fields ?? []).filter((f) => f.show_in_list);
  // 쪽 링크·정렬 바꾸기는 검색어를 지킨다. 없으면 싣지 않는다(검색어 없는 주소는 2-B 그대로)
  const withQ: Record<string, string> = q ? { q } : {};
  const pageLink = (p: number) => `?${new URLSearchParams({ page: String(p), ...(sort ? { sort } : {}), ...withQ })}`;
  const date = (p: Item) => p.created_at && new Date(p.created_at).toLocaleDateString();
  return (
    <main className={PAGE_TEMPLATES[templateOf(board.data.skin)].main}>
      <title>{site.data ? `${name} – ${site.data.name}` : name}</title>
      <h1 ref={heading} tabIndex={-1} className="mb-4 text-2xl font-semibold outline-none [overflow-wrap:anywhere]">{name}</h1>
      <div className="mb-4 flex flex-wrap items-center gap-x-4 gap-y-2 text-sm">
        {list && <p>{list.capped ? "전체 10,000건 이상" : `전체 ${list.total}건`}</p>}
        <div className="flex items-center gap-2">
          <Label htmlFor="sort">정렬</Label>
          <select
            id="sort"
            className="h-8 rounded-lg border border-input bg-transparent px-2.5 text-base md:text-sm"
            value={SORTS.find(([key]) => key === sort)?.[0] ?? "latest"}
            onChange={(e) => setParams({ sort: e.target.value, ...withQ })}
          >
            {SORTS.map(([key, label]) => <option key={key} value={key}>{label}</option>)}
          </select>
        </div>
        {board.data.can?.write === true && <Link to={`/board/${slug}/write`} className="underline">글쓰기</Link>}
        {/* 쪽은 1로(page 를 싣지 않는다). 빈 검색어면 q 를 뺀다 — 게시판 전체 */}
        <form
          role="search"
          aria-label="게시판 안 검색"
          className="flex min-w-0 items-center gap-2"
          onSubmit={(e) => {
            e.preventDefault();
            const next = String(new FormData(e.currentTarget).get("q") ?? "").trim();
            setParams({ ...(sort ? { sort } : {}), ...(next ? { q: next } : {}) });
          }}
        >
          <Label htmlFor="board-q" className="sr-only">게시판 안 검색</Label>
          <Input id="board-q" type="search" name="q" defaultValue={q ?? ""} className="min-w-0" />
          <Button type="submit" variant="outline">검색</Button>
        </form>
      </div>
      {list && (items.length === 0 ? <p>{q ? "검색 결과가 없습니다" : "글이 없습니다"}</p> : board.data.list_style === "gallery" ? (
        <ul aria-label="글 목록" className="grid grid-cols-2 gap-4 sm:grid-cols-3">
          {items.map((p) => (
            <li key={p.id} className="min-w-0">
              <TitleBlock slug={slug} p={p} listed={listed} thumb={<Thumb cover={p.cover} />} />
              <span className="mt-1 block text-sm [overflow-wrap:anywhere]"><span className="sr-only">글쓴이 </span>{p.author_name ?? "이름 없음"}</span>
              <span className="block text-sm"><span className="sr-only">날짜 </span>{date(p)}</span>
            </li>
          ))}
        </ul>
      ) : (
        <>
          <div aria-hidden="true" className={`hidden border-b pb-1 text-sm font-semibold ${GRID}`}>
            <span>제목</span><span>글쓴이</span><span>날짜</span><span>조회</span>
          </div>
          <ul aria-label="글 목록" className="divide-y">
            {items.map((p) => (
              <li key={p.id} className={`flex flex-wrap gap-x-3 gap-y-1 py-2 ${GRID}`}>
                <span className="w-full min-w-0 sm:w-auto">
                  <TitleBlock slug={slug} p={p} listed={listed} />
                </span>
                <span className="min-w-0 text-sm [overflow-wrap:anywhere]"><span className="sr-only">글쓴이 </span>{p.author_name ?? "이름 없음"}</span>
                <span className="text-sm"><span className="sr-only">날짜 </span>{date(p)}</span>
                <span className="text-sm"><span className="sr-only">조회 </span>{p.view_count}</span>
              </li>
            ))}
          </ul>
        </>
      ))}
      {list && <Pagination page={list.page ?? 1} lastPage={list.last_page ?? 1} link={pageLink} />}
    </main>
  );
}
