import { lazy, Suspense, useState } from "react";
import { Link } from "react-router";
import { useMe } from "@/features/auth/useMe";
import { PAGE_TEMPLATES, templateOf } from "@/features/page/pageTemplates";
import { useFocusOnMount } from "@/shared/lib/useFocusOnMount";
import { RichHtml } from "@/shared/ui/RichHtml";
import { useHome } from "./useHome";
import { useSite } from "./useSite";

// 신상품 카드는 따로 받는다 — cms 방문자는 받지 않는다. 실패하면 구역만 고정 문구(홈 전체를 대체하지 않는다)
const HomeProducts = lazy(() =>
  import("./HomeProducts").catch(() => ({ default: () => <p role="alert">신상품을 불러오지 못했습니다</p> })),
);

/**
 * P-201 홈(홈 스펙 2절). 위에서 아래로 소개(관리자가 고른 발행 페이지)·최근 글(cms)·신상품(shop)이고, 없는 구역은 그리지 않는다.
 * 모두 비어 있고 관리 권한이 있으면 다음 할 일을 안내한다. 글은 익명 기준이라 요청자마다 달라지지 않는다.
 */
export function HomePage() {
  const site = useSite();
  const me = useMe();
  const home = useHome();
  const page = home.data?.page ?? null;
  const posts = home.data?.posts ?? [];
  // shop 의 신상품은 부품이 조회하고 개수만 알린다(쇼핑몰 주소가 cms 묶음에 들지 않게). 알리기 전에는 비어 있다고 말하지 않는다
  const shop = site.data?.type === "shop";
  const [shopCount, setShopCount] = useState<number>();
  const heading = useFocusOnMount<HTMLHeadingElement>(home.data);
  const empty = home.data !== undefined && site.data !== undefined && !page && posts.length === 0 && (!shop || shopCount === 0);
  return (
    <main className={PAGE_TEMPLATES[templateOf(page?.template)].main}>
      {site.data?.name && <title>{site.data.name}</title>}
      <h1 ref={heading} tabIndex={-1} className="mb-4 text-2xl font-semibold outline-none">{page?.title ?? site.data?.name ?? ""}</h1>
      {/* 고정 문구만 — 서버 오류를 되비추지 않는다(NFR-210) */}
      {(site.isError || home.isError) && <p role="alert">{home.isError ? "홈을 불러오지 못했습니다" : "사이트 정보를 불러오지 못했습니다"}</p>}
      {page && <RichHtml html={page.body_html ?? ""} />}
      {posts.length > 0 && (
        <section className="mt-8">
          <h2 className="mb-2 text-xl font-semibold">최근 글</h2>
          <ul className="divide-y">
            {posts.map((p) => (
              <li key={p.id} className="flex flex-wrap items-baseline justify-between gap-x-4 py-2">
                <span className="min-w-0 [overflow-wrap:anywhere]">
                  <span className="mr-2 text-sm text-muted-foreground">{p.board_name}</span>
                  <Link to={`/board/${p.board_slug}/${p.id}`} className="underline">{p.title}</Link>
                </span>
                <span className="text-sm text-muted-foreground">{p.created_at && new Date(p.created_at).toLocaleDateString()}</span>
              </li>
            ))}
          </ul>
        </section>
      )}
      {shop && <Suspense fallback={null}><HomeProducts onCount={setShopCount} /></Suspense>}
      {empty && me.data?.can?.["admin.access"] === true && (
        <p className="mt-4 text-muted-foreground">
          홈이 비어 있습니다. <Link to="/admin/pages" className="underline">페이지 만들기</Link>로 소개를 쓰고{" "}
          <Link to="/admin/settings" className="underline">사이트 설정</Link>에서 홈으로 지정하세요.
        </p>
      )}
    </main>
  );
}
