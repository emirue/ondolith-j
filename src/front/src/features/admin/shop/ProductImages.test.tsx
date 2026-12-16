import { useQuery } from "@tanstack/react-query";
import { act, fireEvent, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, describe, expect, it, vi } from "vitest";
import { api } from "@/shared/api/client";
import { json, mockApi, renderWithQuery } from "@/test-api";
import { ProductImages } from "./ProductImages";

afterEach(() => vi.unstubAllGlobals());

const U = (n: number) => `00000000-0000-4000-8000-${String(n).padStart(12, "0")}`;
const ID = U(100);
const image = (n: number) => ({ id: U(300 + n), width: 800, height: 600 });
const FULL = "사진은 상품마다 10장까지입니다";
const LABEL = "사진 올리기 (jpg·png, 한 장 10MB, 상품마다 10장)";

const problem = (status: number, detail: string) =>
  new Response(JSON.stringify({ status, detail }), { status, headers: { "Content-Type": "application/problem+json" } });

function Harness() {
  const q = useQuery({ queryKey: ["admin", "shop", "product", ID], queryFn: async () => (await api.GET("/api/admin/shop/products/{id}", { params: { path: { id: ID } } })).data! });
  return q.data ? <ProductImages product={q.data} /> : null;
}

type Upload = { body: string; type: string | null };

/** 상세는 images(바뀌는 배열)를 낸다. 사진 POST 는 upload 가 답한다(기본: 10장 아래면 더하고 201, 아니면 409). */
function renderImages({
  count = 0,
  can = { "product.view": true, "product.manage": true } as Record<string, boolean>,
  upload,
}: { count?: number; can?: Record<string, boolean>; upload?: (u: Upload, images: unknown[]) => Response | Promise<Response> } = {}) {
  const images = Array.from({ length: count }, (_, i) => image(i + 1));
  const uploads: Upload[] = [];
  const deletes: string[] = [];
  let gets = 0;
  mockApi(async (req) => {
    const path = new URL(req.url).pathname;
    if (path === "/api/me") return json(200, { can });
    if (req.method === "GET") {
      gets += 1;
      return json(200, { id: ID, name: "시험 상품", slug: "p3a2-shirt", options: [], variants: [], categories: [], category_ids: [], images });
    }
    if (path.endsWith("/delete")) {
      deletes.push(path);
      return new Response(null, { status: 204 });
    }
    expect(path).toBe(`/api/admin/shop/products/${ID}/images`);
    const u = { body: await req.text(), type: req.headers.get("Content-Type") };
    uploads.push(u);
    if (upload) return upload(u, images);
    if (images.length >= 10) return problem(409, FULL);
    images.push(image(images.length + 1));
    return json(201, { id: U(399) });
  });
  renderWithQuery(<Harness />, `/admin/shop/products/${ID}`, { notice: true });
  return { uploads, deletes, gets: () => gets };
}

const png = (name: string) => new File([name], name, { type: "image/png" });
const drop = (target: Element, ...files: File[]) => fireEvent.drop(target, { dataTransfer: { files, types: ["Files"] } });
/** 10 MiB 를 1바이트 넘는 png(바이트를 만들지 않고 크기만) */
const big = (name: string) => Object.defineProperty(png(name), "size", { value: 10 * 1024 * 1024 + 1 });

describe("ProductImages(A-503 사진 칸)", () => {
  it("P3A2_23_세_장은_차례로_보내고_둘째_415_면_파일_이름_알림_뒤_셋째를_보낸다", async () => {
    let release!: () => void;
    const gate = new Promise<void>((r) => (release = r));
    const { uploads, gets } = renderImages({
      upload: async (u, images) => {
        if (u.body === "a.png") await gate;
        if (u.body === "b.png") return problem(415, "jpg·png 사진만 올릴 수 있습니다");
        images.push(image(images.length + 1));
        return json(201, { id: U(399) });
      },
    });
    const u = userEvent.setup();
    await screen.findByLabelText(LABEL);
    await waitFor(() => expect(screen.getByLabelText(LABEL)).toBeEnabled());
    await u.upload(screen.getByLabelText(LABEL), [png("a.png"), png("b.png"), png("c.png")]);
    await waitFor(() => expect(uploads).toHaveLength(1));
    // 올리는 파일 이름을 보인다(FR-721 「고른 파일 이름」 — 고르면 곧바로 올려 칸에 머물지 않는다)
    expect(screen.getByText("사진 1/3 올리는 중 (a.png)")).toHaveAttribute("role", "status");
    // 첫째 응답 전에는 둘째를 보내지 않는다
    await act(() => new Promise((r) => setTimeout(r, 30)));
    expect(uploads).toHaveLength(1);
    release();
    await waitFor(() => expect(uploads.map((x) => x.body)).toEqual(["a.png", "b.png", "c.png"]));
    expect(uploads.every((x) => x.type === "image/png")).toBe(true);
    const alert = await screen.findByRole("alert");
    expect(alert).toHaveTextContent("b.png: jpg·png 사진만 올릴 수 있습니다");
    expect(alert).not.toHaveTextContent("a.png");
    expect(alert).not.toHaveTextContent("c.png");
    // 끝나면 상세를 다시 읽는다
    await waitFor(() => expect(gets()).toBe(2));
    expect(await screen.findAllByRole("img")).toHaveLength(2);
  });

  it("올린_장_수를_알린다(FR-724) — 실패한 장은 빼고, 다_실패하면_알리지_않는다", async () => {
    renderImages({ upload: async (u, images) => (u.body === "b.png" ? problem(415, "jpg·png 사진만 올릴 수 있습니다") : (images.push(image(images.length + 1)), json(201, { id: U(399) }))) });
    const u = userEvent.setup();
    const input = await screen.findByLabelText(LABEL);
    await waitFor(() => expect(input).toBeEnabled());
    await u.upload(input, [png("a.png"), png("b.png"), png("c.png")]);
    await waitFor(() => expect(screen.getByTestId("notice")).toHaveTextContent(/^사진 2장을 올렸습니다$/));
    await waitFor(() => expect(screen.getByLabelText(LABEL)).toBeEnabled());
    await u.upload(screen.getByLabelText(LABEL), [png("b.png")]);
    expect(await screen.findByRole("alert")).toHaveTextContent("b.png");
    expect(screen.getByTestId("notice")).toHaveTextContent(/^$/);
  });

  it("끌어다_놓으면_올리고_jpg_png_가_아니거나_10MiB_를_넘는_파일은_보내지_않고_이름과_이유(FR-721, 6-A)", async () => {
    const { uploads } = renderImages({ count: 2 });
    const input = await screen.findByLabelText(LABEL);
    await waitFor(() => expect(input).toBeEnabled());
    // 놓을 자리를 연다(dragover 의 기본 동작을 막아야 drop 이 온다)
    expect(fireEvent.dragOver(input, { dataTransfer: { types: ["Files"] } })).toBe(false);
    // 놓기의 기본 동작(브라우저가 파일을 연다)을 막는다
    expect(drop(input, png("a.png"), new File(["g"], "b.gif", { type: "image/gif" }), big("c.png"))).toBe(false);
    await waitFor(() => expect(screen.getByTestId("notice")).toHaveTextContent(/^사진 1장을 올렸습니다$/));
    expect(uploads.map((x) => x.body)).toEqual(["a.png"]);
    expect(within(screen.getByRole("alert")).getAllByRole("listitem").map((li) => li.textContent)).toEqual([
      "b.gif: jpg·png 사진만 올릴 수 있습니다",
      "c.png: 사진이 너무 큽니다 (한 장에 10MB 까지)",
    ]);
    expect(await screen.findAllByRole("img")).toHaveLength(3);
  });

  it("받을_수_없는_파일만_놓으면_요청_없이_이유만_앞서_올린_사진은_그대로", async () => {
    const { uploads, gets } = renderImages({ count: 2 });
    const input = await screen.findByLabelText(LABEL);
    await waitFor(() => expect(input).toBeEnabled());
    drop(input, new File(["t"], "a.txt", { type: "text/plain" }));
    expect(await screen.findByRole("alert")).toHaveTextContent("a.txt: jpg·png 사진만 올릴 수 있습니다");
    await act(() => new Promise((r) => setTimeout(r, 30)));
    expect(uploads).toHaveLength(0);
    expect(gets()).toBe(1);
    expect(screen.getAllByRole("img")).toHaveLength(2);
    expect(screen.getByTestId("notice")).toHaveTextContent(/^$/);
  });

  it("10장이면_놓아도_보내지_않는다", async () => {
    const { uploads } = renderImages({ count: 10 });
    const input = await screen.findByLabelText(LABEL);
    await waitFor(() => expect(input).toBeDisabled());
    drop(input, png("a.png"));
    await act(() => new Promise((r) => setTimeout(r, 30)));
    expect(uploads).toHaveLength(0);
    expect(screen.queryByRole("alert")).toBeNull();
  });

  it("P3A2_23_첫_장에_대표_글자_10장이면_입력이_꺼지고_이유_글자", async () => {
    renderImages({ count: 10 });
    const items = await screen.findAllByRole("listitem");
    expect(items).toHaveLength(10);
    expect(items[0]).toHaveTextContent("대표");
    expect(items.slice(1).every((li) => !li.textContent?.includes("대표"))).toBe(true);
    const input = await screen.findByLabelText(LABEL);
    await waitFor(() => expect(input).toBeDisabled());
    expect(input).toHaveAccessibleDescription(FULL);
  });

  it("아홉_장이면_입력이_켜져_있고_이유_글자가_없다", async () => {
    renderImages({ count: 9 });
    const input = await screen.findByLabelText(LABEL);
    await waitFor(() => expect(input).toBeEnabled());
    expect(screen.queryByText(FULL)).toBeNull();
  });

  it("9장에서_세_장을_고르면_첫_장만_올라가고_나머지_둘은_10장_문구", async () => {
    const { uploads } = renderImages({ count: 9 });
    const u = userEvent.setup();
    const input = await screen.findByLabelText(LABEL);
    await waitFor(() => expect(input).toBeEnabled());
    await u.upload(input, [png("a.png"), png("b.png"), png("c.png")]);
    await waitFor(() => expect(uploads).toHaveLength(3));
    const alert = await screen.findByRole("alert");
    expect(within(alert).getAllByRole("listitem").map((li) => li.textContent)).toEqual([`b.png: ${FULL}`, `c.png: ${FULL}`]);
    await waitFor(() => expect(screen.getByLabelText(LABEL)).toBeDisabled());
    expect(screen.getAllByRole("img")).toHaveLength(10);
  });

  it("alt_는_상품_이름_사진_n", async () => {
    renderImages({ count: 2 });
    const imgs = await screen.findAllByRole("img");
    expect(imgs.map((i) => i.getAttribute("alt"))).toEqual(["시험 상품 사진 1", "시험 상품 사진 2"]);
    expect(imgs[0]).toHaveAttribute("src", `/api/admin/shop/images/${U(301)}/thumb`);
  });

  it("지우기는_확인_뒤_보내고_다시_읽는다", async () => {
    const { deletes, gets } = renderImages({ count: 2 });
    const u = userEvent.setup();
    await u.click(await screen.findByRole("button", { name: "사진 2 지우기" }));
    const dialog = await screen.findByRole("alertdialog", { name: "사진을 지울까요?" });
    expect(deletes).toHaveLength(0);
    await u.click(within(dialog).getByRole("button", { name: "확인" }));
    await waitFor(() => expect(deletes).toEqual([`/api/admin/shop/images/${U(302)}/delete`]));
    await waitFor(() => expect(gets()).toBe(2));
    expect(screen.getByTestId("notice")).toHaveTextContent("사진을 지웠습니다");
  });

  it("product_manage_가_없으면_올리기_칸과_지우기가_없다", async () => {
    renderImages({ count: 1, can: { "product.view": true } });
    expect(await screen.findByRole("img")).toBeInTheDocument();
    await waitFor(() => expect(screen.queryByLabelText(LABEL)).toBeNull());
    expect(screen.queryByRole("button", { name: "사진 1 지우기" })).toBeNull();
  });
});
