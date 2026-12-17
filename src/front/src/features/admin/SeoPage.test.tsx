import { screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { Route, Routes } from "react-router";
import { afterEach, describe, expect, it, vi } from "vitest";
import { json, mockApi, renderWithQuery } from "@/test-api";
import { SeoPage } from "./SeoPage";

afterEach(() => vi.unstubAllGlobals());

const PHOTO = "11111111-2222-4333-8444-555555555555";
const NEW_PHOTO = "99999999-2222-4333-8444-555555555555";
const SAVED = {
  description: "옛 설명",
  noindex: false,
  google_verification: "g-1",
  naver_verification: "",
  bing_verification: "",
  robots_extra: "Disallow: /tmp",
  og_image: PHOTO,
};

type Opts = { can?: Record<string, boolean>; seo?: Record<string, unknown>; after?: Record<string, unknown>; upload?: () => Response; save?: () => Response };

/** /api/me 는 고정, GET /api/admin/seo 는 seo(저장에 성공한 뒤로는 after 가 있으면 그것), 사진 올리기·저장에는 upload·save 가 답한다. */
function renderSeo({ can = { "settings.update": true, "page.update": true }, seo = SAVED, after, upload, save }: Opts = {}) {
  let saved = false;
  const f = mockApi((req) => {
    if (req.url.endsWith("/api/me")) return json(200, { user: { id: "u1", email: "op@ondolith.test", role: "operator" }, can: { "admin.access": true, ...can } });
    if (req.url.endsWith("/api/admin/seo") && req.method === "GET") return json(200, saved && after ? after : seo);
    if (req.url.endsWith("/api/admin/pages/media")) return upload ? upload() : json(201, { id: NEW_PHOTO, url: `/api/media/${NEW_PHOTO}` });
    const r = save ? save() : new Response(null, { status: 204 });
    saved ||= r.ok;
    return r;
  });
  renderWithQuery(
    <Routes>
      <Route path="/admin/seo" element={<SeoPage />} />
    </Routes>,
    "/admin/seo",
    { notice: true },
  );
  return f;
}

const calls = (f: ReturnType<typeof mockApi>, path: string, method = "POST") => f.mock.calls.filter(([req]) => req.url.endsWith(path) && req.method === method);

const submit = async () => userEvent.setup().click(await screen.findByRole("button", { name: "저장" }));

describe("검색 노출(A-211)", () => {
  it("처음_값은_GET_api_admin_seo_이고_저장하면_칸을_모두_보내고_알린다", async () => {
    const f = renderSeo();
    const u = userEvent.setup();
    expect(await screen.findByLabelText("기본 설명")).toHaveValue("옛 설명");
    expect(screen.getByLabelText("구글 소유 확인")).toHaveValue("g-1");
    expect(screen.getByLabelText("robots.txt 추가 규칙")).toHaveValue("Disallow: /tmp");
    expect(screen.getByLabelText("검색 노출 끄기")).not.toBeChecked();
    expect(screen.getByRole("img", { name: "지금 대표 이미지" })).toHaveAttribute("src", `/api/media/${PHOTO}`);
    await u.click(screen.getByLabelText("검색 노출 끄기"));
    await u.type(screen.getByLabelText("네이버 소유 확인"), '<meta name="naver-site-verification" content="n-1" />');
    await u.click(screen.getByRole("button", { name: "저장" }));
    await waitFor(() => expect(screen.getByTestId("notice")).toHaveTextContent("검색 노출 설정을 저장했습니다"));
    expect(await calls(f, "/api/admin/seo")[0]![0].json()).toEqual({
      description: "옛 설명",
      noindex: true,
      google_verification: "g-1",
      naver_verification: '<meta name="naver-site-verification" content="n-1" />',
      bing_verification: "",
      robots_extra: "Disallow: /tmp",
      ga4_id: "",
    });
    // 사진을 고르지 않았으면 올리지 않고 og_image 를 보내지 않는다(그대로)
    expect(calls(f, "/api/admin/pages/media")).toHaveLength(0);
    // 성공 뒤 다시 읽는다
    await waitFor(() => expect(calls(f, "/api/admin/seo", "GET")).toHaveLength(2));
  });

  // 6-G(FR-714): 측정 ID 는 공개 화면의 gtag.js 에 실린다. 형식은 서버가 본다(공백 제거·대문자화 뒤 G- + 영숫자). 향상된 측정 안내가 칸에 이어진다
  it("GA4_측정_ID_는_처음_값을_채우고_보내며_안내가_이어지고_오류는_칸_옆", async () => {
    const f = renderSeo({ seo: { ...SAVED, ga4_id: "G-OLD1" }, save: () => json(422, { status: 422, errors: { ga4_id: "G- 로 시작하는 측정 ID 를 넣으세요 (영문·숫자 30자 이하)" } }) });
    const u = userEvent.setup();
    const ga4 = await screen.findByLabelText("GA4 측정 ID");
    expect(ga4).toHaveValue("G-OLD1");
    expect(ga4).toHaveAccessibleDescription(/브라우저 기록 기반 페이지 변경/);
    await u.clear(ga4);
    await u.type(ga4, "ua-123");
    await u.click(screen.getByRole("button", { name: "저장" }));
    expect(await screen.findByText("G- 로 시작하는 측정 ID 를 넣으세요 (영문·숫자 30자 이하)")).toHaveAttribute("id", "ga4_id-error");
    expect(ga4).toHaveAttribute("aria-invalid", "true");
    expect((await calls(f, "/api/admin/seo")[0]![0].json()).ga4_id).toBe("ua-123");
    await waitFor(() => expect(ga4).toHaveFocus());
  });

  it("저장_뒤에는_서버가_정리한_값으로_칸을_다시_채운다", async () => {
    // 서버는 붙여 넣은 태그에서 값만 남기고 robots 줄의 공백·빈 줄을 걷는다(6-B 검토 M-3)
    renderSeo({ after: { ...SAVED, naver_verification: "n-1", robots_extra: "Disallow: /tmp\nDisallow: /x" } });
    const u = userEvent.setup();
    const naver = await screen.findByLabelText("네이버 소유 확인");
    await u.type(naver, '<meta name="naver-site-verification" content="n-1" />');
    const robots = screen.getByLabelText("robots.txt 추가 규칙");
    await u.type(robots, "\n\n   Disallow: /x  ");
    await u.click(screen.getByRole("button", { name: "저장" }));
    await waitFor(() => expect(naver).toHaveValue("n-1"));
    expect(robots).toHaveValue("Disallow: /tmp\nDisallow: /x");
  });

  it("422_errors_는_칸_옆이고_aria_describedby_로_이어지며_알림은_없다", async () => {
    renderSeo({
      save: () => json(422, { status: 422, detail: "입력이 올바르지 않습니다", errors: { description: "쓸 수 없는 문자가 있습니다", robots_extra: "2번째 줄 오류", bing_verification: "값 모양 오류" } }),
    });
    await submit();
    expect(await screen.findByText("쓸 수 없는 문자가 있습니다")).toHaveAttribute("id", "description-error");
    expect(screen.getByLabelText("기본 설명")).toHaveAttribute("aria-invalid", "true");
    expect(screen.getByLabelText("기본 설명")).toHaveAccessibleDescription(/쓸 수 없는 문자가 있습니다$/);
    expect(screen.getByLabelText("robots.txt 추가 규칙")).toHaveAccessibleDescription(/2번째 줄 오류$/);
    expect(screen.getByLabelText("빙 소유 확인")).toHaveAccessibleDescription("값 모양 오류");
    expect(screen.getByLabelText("빙 소유 확인")).toHaveAttribute("aria-invalid", "true");
    expect(screen.getByTestId("notice")).toBeEmptyDOMElement();
    expect(screen.queryByRole("alert")).toBeNull();
    // 알림이 없으니 첫 오류 칸으로 초점이 가야 읽힌다(useSave 의 focus 관례)
    await waitFor(() => expect(screen.getByLabelText("기본 설명")).toHaveFocus());
  });

  it("대표_이미지_오류는_파일_칸에_초점이고_다시_저장하면_올린_사진을_다시_올리지_않는다", async () => {
    let n = 0;
    const f = renderSeo({ save: () => (++n === 1 ? json(422, { status: 422, detail: "입력이 올바르지 않습니다", errors: { og_image: "올린 사진이 아닙니다" } }) : new Response(null, { status: 204 })) });
    const u = userEvent.setup();
    const input = await screen.findByLabelText("새 대표 이미지");
    await u.upload(input, new File(["x"], "a.png", { type: "image/png" }));
    await u.click(screen.getByRole("button", { name: "저장" }));
    expect(await screen.findByText("올린 사진이 아닙니다")).toBeInTheDocument();
    await waitFor(() => expect(input).toHaveFocus());
    await u.click(screen.getByRole("button", { name: "저장" }));
    await waitFor(() => expect(screen.getByTestId("notice")).toHaveTextContent("검색 노출 설정을 저장했습니다"));
    // 422 뒤 다시 저장은 앞서 받은 id 를 쓴다 — 실패마다 media 행이 하나씩 남지 않게
    expect(calls(f, "/api/admin/pages/media")).toHaveLength(1);
    expect((await calls(f, "/api/admin/seo")[1]![0].json()).og_image).toBe(NEW_PHOTO);
  });

  it("고른_사진은_저장할_때_A_310_으로_올리고_받은_id_를_og_image_로_싣는다", async () => {
    const f = renderSeo();
    const u = userEvent.setup();
    const file = new File([new Uint8Array([0x89, 0x50, 0x4e, 0x47])], "a.png", { type: "image/png" });
    await u.upload(await screen.findByLabelText("새 대표 이미지"), file);
    await u.click(screen.getByRole("button", { name: "저장" }));
    await waitFor(() => expect(calls(f, "/api/admin/seo")).toHaveLength(1));
    const [up] = calls(f, "/api/admin/pages/media")[0]!;
    expect(up.headers.get("Content-Type")).toBe("image/png");
    expect(new Uint8Array(await up.arrayBuffer())).toEqual(new Uint8Array([0x89, 0x50, 0x4e, 0x47]));
    expect((await calls(f, "/api/admin/seo")[0]![0].json()).og_image).toBe(NEW_PHOTO);
    await waitFor(() => expect(screen.getByTestId("notice")).toHaveTextContent("검색 노출 설정을 저장했습니다"));
  });

  it("사진_올리기가_실패하면_저장하지_않고_그_실패를_알린다", async () => {
    const f = renderSeo({ upload: () => json(422, { status: 422, detail: "사진 형식이 선언과 다릅니다" }) });
    const u = userEvent.setup();
    await u.upload(await screen.findByLabelText("새 대표 이미지"), new File(["x"], "a.png", { type: "image/png" }));
    await u.click(screen.getByRole("button", { name: "저장" }));
    expect(await screen.findByRole("alert")).toHaveTextContent("사진 형식이 선언과 다릅니다");
    expect(calls(f, "/api/admin/seo")).toHaveLength(0);
    expect(screen.getByTestId("notice")).toBeEmptyDOMElement();
  });

  it("대표_이미지_빼기는_og_image_를_빈_값으로_보낸다", async () => {
    const f = renderSeo();
    const u = userEvent.setup();
    await u.click(await screen.findByLabelText("대표 이미지 빼기"));
    await u.click(screen.getByRole("button", { name: "저장" }));
    await waitFor(() => expect(calls(f, "/api/admin/seo")).toHaveLength(1));
    expect((await calls(f, "/api/admin/seo")[0]![0].json()).og_image).toBe("");
  });

  it("page_update_가_없으면_사진_칸_대신_안내이고_대표_이미지가_없으면_미리보기가_없다", async () => {
    renderSeo({ can: { "settings.update": true }, seo: { ...SAVED, og_image: "" } });
    expect(await screen.findByText("사진을 올리려면 페이지 편집 권한(page.update)이 있어야 합니다")).toBeInTheDocument();
    expect(screen.queryByLabelText(/대표 이미지 파일|새 대표 이미지/)).toBeNull();
    expect(screen.queryByRole("img")).toBeNull();
    expect(screen.queryByLabelText("대표 이미지 빼기")).toBeNull();
  });

  it("settings_update_가_없으면_폼_대신_권한이_없습니다이고_읽지_않는다", async () => {
    const f = renderSeo({ can: { "settings.update": false } });
    expect(await screen.findByText("권한이 없습니다")).toBeInTheDocument();
    expect(screen.queryByLabelText("기본 설명")).toBeNull();
    expect(calls(f, "/api/admin/seo", "GET")).toHaveLength(0);
  });
});
