import { Slice } from "@tiptap/pm/model";
import { NodeSelection } from "@tiptap/pm/state";
import { Editor } from "@tiptap/react";
import { act, cleanup, render, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { readFileSync } from "node:fs";
import { MemoryRouter } from "react-router";
import { afterEach, describe, expect, it, vi } from "vitest";
import { api } from "@/shared/api/client";
import { linkHref } from "@/shared/lib/linkHref";
import { RichHtml } from "@/shared/ui/RichHtml";
import { json, mockApi, renderWithQuery } from "@/test-api";
import { ALLOWED_TAGS, editorInvariant, editorRows, links, vectors } from "@/test-vectors";
import { EXTENSIONS, RichEditor, useRichEditor, type PhotoUpload } from "./RichEditor";

// jsdom 의 Range 에는 레이아웃 API 가 없다. focus 명령의 scrollIntoView 가 prosemirror-view coordsAtPos 로 부른다
Range.prototype.getClientRects = () => [] as unknown as DOMRectList;
Range.prototype.getBoundingClientRect = () => new DOMRect();

let current: Editor | null = null;

// 관리 편집 화면(PageEditPage)이 넘기는 것과 같은 A-310 함수 — 경로 글자는 부르는 쪽에만 있다(해석 17)
const a310: PhotoUpload = (file) =>
  api.POST("/api/admin/pages/media", { body: file as unknown as string, bodySerializer: (b) => b, headers: { "Content-Type": file.type } });

function Harness({ content = "<p>가나다</p>", upload }: { content?: string; upload?: boolean }) {
  const editor = useRichEditor(content);
  current = editor;
  return <RichEditor editor={editor} label="본문" labelId="body-label" upload={upload ? a310 : undefined} />;
}

// 401 의 로그인 링크가 지금 주소를 쓴다 — 라우터로 감싼다
function setup(content?: string, { upload = false, applyAccept = true } = {}) {
  render(
    <MemoryRouter initialEntries={["/admin/pages/new"]}>
      <Harness content={content} upload={upload} />
    </MemoryRouter>,
  );
  return { user: userEvent.setup({ applyAccept }), editor: current! };
}

// 싣고 꺼낸다(1-C2 스펙 5.2). 편집기마다 새로 만들고 지운다
function load(content: string) {
  const editor = new Editor({ extensions: EXTENSIONS, content });
  const html = editor.getHTML();
  editor.destroy();
  return html;
}

const BUTTONS = ["굵게", "기울임", "제목 2", "제목 3", "글머리 목록", "번호 목록", "인용", "링크"];

describe("RichEditor", () => {
  it("jsdom_에서_편집기가_뜬다", () => {
    const editor = new Editor({ extensions: EXTENSIONS, content: "<p>a</p>" });
    expect(editor.getHTML()).toBe("<p>a</p>");
    editor.destroy();
  });

  it("도구_막대_단추마다_aria_pressed_가_상태를_따른다", async () => {
    for (const name of BUTTONS) {
      // 단추마다 새 편집기 — 앞 단추의 상태가 섞이지 않게. 링크는 고른 글자에 링크를 걸어 본다
      const { user, editor } = setup();
      const toolbar = within(screen.getByRole("toolbar", { name: "서식" }));
      expect(toolbar.getByRole("button", { name, pressed: false }), name).toBeInTheDocument();
      if (name === "링크") {
        editor.commands.setTextSelection({ from: 1, to: 3 });
        await user.type(screen.getByLabelText("링크 주소"), "/about");
        await user.click(screen.getByRole("button", { name: "적용" }));
        editor.commands.setTextSelection(2);
      } else {
        editor.commands.selectAll();
        await user.click(toolbar.getByRole("button", { name }));
      }
      expect(await toolbar.findByRole("button", { name, pressed: true }), name).toBeInTheDocument();
      cleanup();
    }
  });

  it("링크_입력이_javascript_와_protocol_relative_를_거부한다", async () => {
    for (const bad of ["javascript:alert(1)", "//evil.example"]) {
      const { user, editor } = setup();
      editor.commands.setTextSelection({ from: 1, to: 3 });
      const input = screen.getByLabelText("링크 주소");
      await user.type(input, bad);
      await user.click(screen.getByRole("button", { name: "적용" }));
      expect(screen.getByText("사용할 수 없는 링크입니다"), bad).toBeInTheDocument();
      expect(input).toHaveAttribute("aria-invalid", "true");
      expect(input).toHaveFocus();
      expect(editor.getHTML()).not.toContain("<a");
      cleanup();
    }
  });

  it("고른_글자가_없으면_안내", async () => {
    const { user, editor } = setup();
    editor.commands.setTextSelection(2);
    await user.type(screen.getByLabelText("링크 주소"), "/about");
    await user.click(screen.getByRole("button", { name: "적용" }));
    expect(screen.getByText("링크로 만들 글자를 먼저 고르세요")).toBeInTheDocument();
    expect(editor.getHTML()).not.toContain("<a");
  });

  it("저장값은_입력_문자열_그대로", async () => {
    const { user, editor } = setup();
    editor.commands.setTextSelection({ from: 1, to: 3 });
    await user.type(screen.getByLabelText("링크 주소"), "https://EXAMPLE.com/");
    await user.click(screen.getByRole("button", { name: "적용" }));
    expect(editor.getHTML()).toBe('<p><a href="https://EXAMPLE.com/">가나</a>다</p>');
  });

  it("링크_빼기", async () => {
    const { user, editor } = setup('<p><a href="/about">가나</a>다</p>');
    editor.commands.setTextSelection(2);
    await user.click(screen.getByRole("button", { name: "링크 빼기" }));
    expect(editor.getHTML()).toBe("<p>가나다</p>");
  });

  it("라벨을_누르면_편집기에_초점", async () => {
    const { user } = setup();
    const box = screen.getByRole("textbox", { name: "본문" });
    expect(box).toHaveAttribute("aria-multiline", "true");
    await user.click(screen.getByText("본문"));
    // Tiptap focus 명령은 requestAnimationFrame 안에서 초점을 준다(core/src/commands/focus.ts)
    await vi.waitFor(() => expect(box).toHaveFocus());
  });

  // ---- 편집기 ↔ 서버 짝(스펙 5절). 백엔드 RichTextTest 가 같은 editor.json 의 editor 열을 clean 한다 ----

  it("editor_json_의_모든_줄에서_편집기_출력이_editor_와_같다", () => {
    expect(editorRows).toHaveLength(23);
    const diff = editorRows.filter((r) => load(r.input) !== r.editor).map((r) => `${r.id}: ${load(r.input)}`);
    expect(diff).toEqual([]);
  });

  it("편집기_출력은_DOMPurify_가_바꾸지_않는다", () => {
    // 지도 블록(6-H)은 사이트 설정의 키를 읽고 블록 안에 이름·링크를 그린다 — 그 그림은 빼고 DOMPurify 가 넣은 그대로를 본다
    mockApi(() => json(200, { name: "s", type: "cms" }));
    for (const r of editorRows) {
      const copy = renderWithQuery(<RichHtml html={r.editor} />).container.querySelector(".rich")!.cloneNode(true) as Element;
      for (const block of copy.querySelectorAll("div[data-map]")) block.replaceChildren();
      expect(copy.innerHTML, r.id).toBe(r.editor);
      cleanup();
    }
  });

  it("편집기_출력을_다시_실어도_같다", () => {
    const diff = editorRows.filter((r) => load(r.editor) !== r.editor).map((r) => `${r.id}: ${load(r.editor)}`);
    expect(diff).toEqual([]);
  });

  it("links_allow_값은_편집기에서_링크로_남는다", () => {
    for (const url of links.allow) {
      const attr = url.replaceAll("&", "&amp;").replaceAll('"', "&quot;");
      const body = new DOMParser().parseFromString(load(`<p><a href="${attr}">x</a></p>`), "text/html").body;
      // a.href 는 jsdom 이 절대 주소로 푼다 — 속성 문자열로 본다
      expect(body.querySelector("a")?.getAttribute("href"), url).toBe(url);
    }
  });

  it("vectors_입력을_실은_편집기_출력의_불변식", () => {
    expect(vectors).toHaveLength(118);
    const bad = vectors.flatMap((v) => {
      const body = new DOMParser().parseFromString(load(v.input), "text/html").body;
      const hrefs = [...body.querySelectorAll("[href]")].map((a) => a.getAttribute("href")!);
      return [...editorInvariant(body, ALLOWED_TAGS), ...hrefs.filter((h) => linkHref(h) === null).map((h) => `linkHref 거부 ${h}`)].map((b) => `${v.id}: ${b}`);
    });
    expect(bad).toEqual([]);
  });

  it("붙은_DOM_의_사진에_style_속성이_없다", () => {
    // CSP style-src-attr 'none'(1-C2 m-6)은 붙은 DOM 을 본다. 브라우저 판정은 E2E
    setup('<img src="/api/media/00000000-0000-4000-8000-000000000001" alt="a" style="color:red" width="1">');
    const img = document.querySelector(".ProseMirror img");
    expect(img).not.toBeNull();
    expect(img!.hasAttribute("style")).toBe(false);
  });

  it("마크다운_사진_입력_규칙이_없다", () => {
    // 친 글자로 아무 주소의 사진이 생기지 않게(1-C3 스펙 8.1). 끝 글자 ")" 를 입력 규칙 처리기에 넘긴다
    const editor = new Editor({ extensions: EXTENSIONS, content: "<p>![a](https://evil.example/x.png</p>" });
    const end = editor.state.doc.content.size - 1;
    editor.view.someProp("handleTextInput", (f) => f(editor.view, end, end, ")", () => editor.state.tr.insertText(")", end)));
    expect(editor.getHTML()).not.toContain("<img");
    editor.destroy();
  });

  it("끝이_목록인_문서에_트랜잭션을_내도_빈_문단이_붙지_않는다", () => {
    // editor.json 은 싣기만 해 TrailingNode(끝에 빈 문단을 붙이는 appendTransaction)를 걸지 못한다
    const editor = new Editor({ extensions: EXTENSIONS, content: "<ul><li><p>a</p></li></ul>" });
    editor.commands.setTextSelection(1);
    expect(editor.getHTML()).toBe("<ul><li><p>a</p></li></ul>");
    editor.destroy();
  });
});

// ---- 사진 단추·올리기·대체 글 칸(1-C3 스펙 8.2·8.3) ----

const U = "00000000-0000-4000-8000-000000000001";
const SRC = `/api/media/${U}`;
const PHOTO = `<img src="${SRC}" alt="a">`;
const png = (bytes = [1, 2, 3]) => new File([new Uint8Array(bytes)], "a.png", { type: "image/png" });
const created = () => json(201, { id: U, url: SRC });
const problem = (status: number, detail: string) =>
  new Response(JSON.stringify({ status, detail }), { status, headers: { "Content-Type": "application/problem+json" } });
const fileInput = () => screen.getByLabelText("사진 파일") as HTMLInputElement;
const photoButton = () => screen.getByRole("button", { name: /^(사진|올리는 중…)$/ });
const uploads = (f: ReturnType<typeof mockApi>) => f.mock.calls.filter(([r]) => new URL(r.url).pathname === "/api/admin/pages/media");

describe("RichEditor 사진", () => {
  afterEach(() => vi.unstubAllGlobals());

  it("RichEditor_소스에는_API_경로_글자가_없다", () => {
    // 공개 쓰기 chunk 와 관리 chunk 가 이 파일을 함께 싣는다 — 관리자 올리기 경로가 공개 쓰기 JS 에 실리지 않게(2-B 해석 18, S-22)
    const src = readFileSync("src/shared/ui/RichEditor.tsx", "utf-8");
    expect(src).not.toContain("/api/admin/");
    expect(src).not.toContain("/api/boards/");
  });

  it("upload_가_없으면_사진_단추가_없다", () => {
    setup();
    expect(screen.queryByRole("button", { name: "사진" })).toBeNull();
    expect(screen.queryByLabelText("사진 파일")).toBeNull();
    expect(screen.queryByLabelText("대체 글")).toBeNull();
    cleanup();
    setup(undefined, { upload: true });
    const button = within(screen.getByRole("toolbar", { name: "서식" })).getByRole("button", { name: "사진" });
    expect(button).not.toHaveAttribute("aria-pressed");
    expect(fileInput()).toHaveAttribute("accept", "image/jpeg,image/png");
    expect(screen.getByLabelText("대체 글")).toBeInTheDocument();
  });

  it("10MiB_더하기_1_파일과_gif_는_요청_없이_안내", async () => {
    const f = mockApi(() => created());
    const { user } = setup(undefined, { upload: true, applyAccept: false });
    await user.upload(fileInput(), new File([new Uint8Array([1])], "a.gif", { type: "image/gif" }));
    expect(screen.getByRole("alert")).toHaveTextContent("jpg·png 사진만 올릴 수 있습니다");
    const big = png();
    Object.defineProperty(big, "size", { value: 10_485_761 });
    await user.upload(fileInput(), big);
    expect(screen.getByRole("alert")).toHaveTextContent("사진이 너무 큽니다 (한 장에 10MB 까지)");
    expect(f).not.toHaveBeenCalled();
  });

  it("201_이면_서버_url_의_img_가_들어가고_대체_글_칸_값이_alt", async () => {
    document.cookie = "XSRF-TOKEN=t-1";
    let sent: { type: string | null; token: string | null; bytes: number[] } | null = null;
    const f = mockApi(async (req) => {
      sent = { type: req.headers.get("Content-Type"), token: req.headers.get("X-XSRF-TOKEN"), bytes: [...new Uint8Array(await req.arrayBuffer())] };
      return created();
    });
    const { user, editor } = setup(undefined, { upload: true });
    await user.type(screen.getByLabelText("대체 글"), "설명");
    await user.upload(fileInput(), png([7, 8, 9]));
    await waitFor(() => expect(editor.getHTML()).toContain(`<img src="${SRC}" alt="설명">`));
    expect(uploads(f)).toHaveLength(1);
    expect(uploads(f)[0][0].method).toBe("POST");
    expect(sent).toEqual({ type: "image/png", token: "t-1", bytes: [7, 8, 9] });
    expect(screen.queryByRole("alert")).toBeNull();
    // 다음 사진에 같은 대체 글이 붙지 않게 넣은 뒤 칸을 비운다(최종 검토 m-1)
    expect(screen.getByLabelText("대체 글")).toHaveValue("");
  });

  it("422_detail_이_알림에_413_은_고정_문구", async () => {
    let next = problem(422, "사진 형식이 맞지 않습니다");
    mockApi(() => next);
    const { user, editor } = setup(undefined, { upload: true });
    await user.upload(fileInput(), png());
    expect(await screen.findByRole("alert")).toHaveTextContent("사진 형식이 맞지 않습니다");
    next = problem(413, "요청 본문이 너무 큽니다");
    await user.upload(fileInput(), png());
    await waitFor(() => expect(screen.getByRole("alert")).toHaveTextContent("사진이 너무 큽니다 (한 장에 10MB 까지)"));
    expect(editor.getHTML()).not.toContain("<img");
  });

  it("detail_이_없는_오류_응답은_올리지_못했다는_문구", async () => {
    mockApi(() => new Response("<html>bad gateway</html>", { status: 502, headers: { "Content-Type": "text/html" } }));
    const { user } = setup(undefined, { upload: true });
    await user.upload(fileInput(), png());
    expect(await screen.findByRole("alert")).toHaveTextContent("사진을 올리지 못했습니다. 다시 시도하세요");
  });

  it("401_이면_새_탭_로그인_링크", async () => {
    mockApi(() => problem(401, "로그인이 필요합니다"));
    const { user } = setup(undefined, { upload: true });
    await user.upload(fileInput(), png());
    const alert = await screen.findByRole("alert");
    expect(alert).toHaveTextContent("로그인이 끝났습니다");
    const link = within(alert).getByRole("link", { name: "다시 로그인" });
    expect(link).toHaveAttribute("target", "_blank");
    expect(link).toHaveAttribute("href", `/login?next=${encodeURIComponent("/admin/pages/new")}`);
  });

  it("대체_글에_꺾쇠면_칸_오류이고_사진은_그대로", async () => {
    const { user, editor } = setup(PHOTO, { upload: true });
    editor.commands.setNodeSelection(0);
    const input = screen.getByLabelText("대체 글");
    await user.type(input, "a<b");
    await user.click(screen.getByRole("button", { name: "대체 글 적용" }));
    const error = screen.getByText("대체 글에는 < 와 > 를 쓸 수 없습니다");
    expect(input).toHaveAttribute("aria-invalid", "true");
    expect(input).toHaveAttribute("aria-describedby", error.id);
    expect(input).toHaveFocus();
    expect(editor.getHTML()).toBe(PHOTO);
  });

  it("꺾쇠_대체_글로_사진을_고르면_요청_없이_칸_오류", async () => {
    const f = mockApi(() => created());
    const { user } = setup(undefined, { upload: true });
    const input = screen.getByLabelText("대체 글");
    await user.type(input, "a>b");
    await user.upload(fileInput(), png());
    expect(screen.getByText("대체 글에는 < 와 > 를 쓸 수 없습니다")).toBeInTheDocument();
    expect(input).toHaveAttribute("aria-invalid", "true");
    expect(f).not.toHaveBeenCalled();
  });

  it("사진을_고르고_대체_글_적용이면_alt_가_바뀐다_비우면_alt_가_없다", async () => {
    const { user, editor } = setup(PHOTO, { upload: true });
    const input = screen.getByLabelText("대체 글");
    editor.commands.setNodeSelection(0);
    await user.type(input, "새 설명");
    await user.click(screen.getByRole("button", { name: "대체 글 적용" }));
    expect(editor.getHTML()).toBe(`<img src="${SRC}" alt="새 설명">`);
    await user.clear(input);
    editor.commands.setNodeSelection(0);
    await user.click(screen.getByRole("button", { name: "대체 글 적용" }));
    expect(editor.getHTML()).toBe(`<img src="${SRC}">`);
  });

  it("고른_사진_없이_적용하면_안내", async () => {
    const { user, editor } = setup(`<p>가나</p>${PHOTO}`, { upload: true });
    // 사진까지 걸친 글자 선택은 「고른 사진」이 아니다
    editor.commands.setTextSelection({ from: 1, to: editor.state.doc.content.size });
    await user.type(screen.getByLabelText("대체 글"), "x");
    await user.click(screen.getByRole("button", { name: "대체 글 적용" }));
    expect(screen.getByText("대체 글을 넣을 사진을 먼저 고르세요")).toBeInTheDocument();
    expect(editor.getHTML()).toBe(`<p>가나</p>${PHOTO}`);
  });

  it("같은_파일을_다시_골라도_다시_올린다", async () => {
    const f = mockApi(() => created());
    const { user, editor } = setup(undefined, { upload: true });
    const file = png();
    for (const n of [1, 2]) {
      await user.upload(fileInput(), file);
      await waitFor(() => expect(editor.getHTML().split("<img").length - 1).toBe(n));
      expect(fileInput().value).toBe("");
    }
    expect(uploads(f)).toHaveLength(2);
  });

  it("올리는_중에는_다시_눌러도_요청이_하나", async () => {
    let release = () => {};
    const gate = new Promise<void>((r) => (release = r));
    const f = mockApi(async () => {
      await gate;
      return created();
    });
    const { user, editor } = setup(undefined, { upload: true });
    await user.upload(fileInput(), png());
    const button = await screen.findByRole("button", { name: "올리는 중…" });
    expect(button).toHaveAttribute("aria-disabled", "true");
    await user.click(button);
    await user.upload(fileInput(), png([4]));
    expect(uploads(f)).toHaveLength(1);
    await act(async () => release());
    await waitFor(() => expect(photoButton()).toHaveTextContent("사진"));
    expect(editor.getHTML().split("<img").length - 1).toBe(1);
    expect(uploads(f)).toHaveLength(1);
  });

  it("올리는_동안_쓴_글자가_201_뒤에도_남는다", async () => {
    let release = () => {};
    const gate = new Promise<void>((r) => (release = r));
    mockApi(async () => {
      await gate;
      return created();
    });
    const { user, editor } = setup(undefined, { upload: true });
    await user.upload(fileInput(), png());
    await screen.findByRole("button", { name: "올리는 중…" });
    act(() => {
      editor.chain().setTextSelection(4).insertContent("라").run();
    });
    await act(async () => release());
    await waitFor(() => expect(editor.getHTML()).toContain(`<img src="${SRC}">`));
    expect(editor.getHTML()).toContain("가나다라");
  });

  it("올리는_동안_대체_글에_꺾쇠를_쓰면_alt_없이_들어가고_칸_오류", async () => {
    let release = () => {};
    const gate = new Promise<void>((r) => (release = r));
    mockApi(async () => {
      await gate;
      return created();
    });
    const { user, editor } = setup(undefined, { upload: true });
    await user.upload(fileInput(), png());
    await screen.findByRole("button", { name: "올리는 중…" });
    const input = screen.getByLabelText("대체 글");
    await user.type(input, "a<b");
    await act(async () => release());
    await waitFor(() => expect(editor.getHTML()).toContain(`<img src="${SRC}">`));
    expect(screen.getByText("대체 글에는 < 와 > 를 쓸 수 없습니다")).toBeInTheDocument();
    expect(input).toHaveAttribute("aria-invalid", "true");
    // 오류 문구가 가리키는 값은 비우지 않는다
    expect(input).toHaveValue("a<b");
  });

  it("201_이어도_서버_꼴_주소가_아니면_넣지_않고_알림", async () => {
    mockApi(() => json(201, { id: U, url: "https://evil.example/x.png" }));
    const { user, editor } = setup(undefined, { upload: true });
    await user.upload(fileInput(), png());
    expect(await screen.findByRole("alert")).toHaveTextContent("사진을 올리지 못했습니다. 다시 시도하세요");
    expect(editor.getHTML()).not.toContain("<img");
  });

  it("네트워크_실패면_알림이_뜨고_단추가_다시_풀린다", async () => {
    mockApi(() => {
      throw new TypeError("Failed to fetch");
    });
    const { user, editor } = setup(undefined, { upload: true });
    await user.upload(fileInput(), png());
    expect(await screen.findByRole("alert")).toHaveTextContent("사진을 올리지 못했습니다. 다시 시도하세요");
    expect(photoButton()).toHaveTextContent("사진");
    expect(photoButton()).not.toHaveAttribute("aria-disabled");
    expect(editor.getHTML()).not.toContain("<img");
  });

  // 최종 검토 C-1·m-2: 넣은 사진이 노드 선택으로 남으면 다음 사진·글자가 그 사진을 바꾼다. 장마다 다른 주소로 순서를 본다
  const nth = (n: number) => `/api/media/00000000-0000-4000-8000-00000000000${n}`;
  const numbered = () => {
    let n = 0;
    return mockApi(() => json(201, { id: U, url: nth(++n) }));
  };
  const imgs = (e: Editor) => [...e.getHTML().matchAll(/<img src="([^"]+)"/g)].map((m) => m[1]);
  const frame = () => act(() => new Promise<void>((r) => requestAnimationFrame(() => r())));

  it.each([
    ["빈 새 페이지", "", 1],
    ["글 끝", "<p>가나다</p>", 4],
    ["글 뒤 빈 문단", "<p>가나다</p><p></p>", 6],
    ["두 문단 중 앞 문단 끝", "<p>가나</p><p>다라</p>", 3],
    ["문서 맨 앞", "<p>가나다</p>", 1],
  ])("%s: 두 장 연달아 넣으면 두 장 다 순서대로 남고 이어 친 글자는 사진 뒤", async (_name, content, at) => {
    numbered();
    const { user, editor } = setup(content, { upload: true });
    act(() => void editor.commands.setTextSelection(at));
    await user.upload(fileInput(), png());
    await waitFor(() => expect(imgs(editor)).toEqual([nth(1)]));
    expect(editor.state.selection).not.toBeInstanceOf(NodeSelection);
    await user.upload(fileInput(), png());
    await waitFor(() => expect(imgs(editor)).toEqual([nth(1), nth(2)]));
    expect(editor.state.selection).not.toBeInstanceOf(NodeSelection);
    act(() => void editor.commands.insertContent("마"));
    const html = editor.getHTML();
    expect(imgs(editor)).toEqual([nth(1), nth(2)]);
    expect(html.indexOf("마")).toBeGreaterThan(html.indexOf(nth(2)));
    // 원래 글은 그대로
    for (const t of ["가나다", "가나", "다라"].filter((t) => content.includes(t))) expect(html).toContain(t);
  });

  it("범위를_고른_채_201_이면_고른_글은_남고_사진은_범위_뒤", async () => {
    numbered();
    const { user, editor } = setup("<p>가나</p><p>다라</p>", { upload: true });
    act(() => void editor.commands.setTextSelection({ from: 1, to: 3 }));
    await user.upload(fileInput(), png());
    await waitFor(() => expect(editor.getHTML()).toBe(`<p>가나</p><img src="${nth(1)}"><p>다라</p>`));
    act(() => void editor.commands.selectAll());
    await user.upload(fileInput(), png());
    await waitFor(() => expect(editor.getHTML()).toBe(`<p>가나</p><img src="${nth(1)}"><p>다라</p><img src="${nth(2)}">`));
  });

  it("올리는_동안_제목에_친_글자는_201_뒤에도_제목에_남는다", async () => {
    let release = () => {};
    const gate = new Promise<void>((r) => (release = r));
    mockApi(async () => {
      await gate;
      return created();
    });
    const title = document.body.appendChild(Object.assign(document.createElement("input"), { "aria-label": "제목" }));
    try {
      const { user, editor } = setup(undefined, { upload: true });
      await user.upload(fileInput(), png());
      await screen.findByRole("button", { name: "올리는 중…" });
      await user.click(title);
      await user.keyboard("가");
      await act(async () => release());
      await waitFor(() => expect(editor.getHTML()).toContain(`<img src="${SRC}">`));
      // Tiptap 의 focus 는 다음 프레임에 일어난다
      await frame();
      expect(title).toHaveFocus();
      await user.keyboard("나");
      expect(title).toHaveValue("가나");
    } finally {
      title.remove();
    }
  });

  // Chrome 은 파일 고르기 창이 닫히면 누른 단추로 초점이 돌아온다. macOS 의 Safari·Firefox 는 단추를 눌러도 초점을 주지
  // 않아 초점이 어디에도 없다(body)
  it.each([
    ["사진 단추", () => photoButton().focus()],
    ["어디에도 없음(body)", () => (document.activeElement as HTMLElement | null)?.blur()],
  ])("초점이_%s_에_있던_채_201_이면_편집기에_초점", async (_name, place) => {
    let release = () => {};
    const gate = new Promise<void>((r) => (release = r));
    mockApi(async () => {
      await gate;
      return created();
    });
    const { user, editor } = setup(undefined, { upload: true });
    await user.upload(fileInput(), png());
    act(place);
    expect(editor.view.dom).not.toHaveFocus();
    await act(async () => release());
    await waitFor(() => expect(editor.getHTML()).toContain(`<img src="${SRC}">`));
    await frame();
    expect(editor.view.dom).toHaveFocus();
  });

  it("파일만_든_drop_과_paste_는_막고_안내", () => {
    // jsdom 에는 DragEvent·DataTransfer·posAtCoords 가 없다 — 처리기를 바로 부른다(배선은 E2E 「파일 끌어 놓기·붙여넣기」)
    const transfer = (type = "", value = "") => ({ files: [png()], getData: (t: string) => (t === type ? value : "") }) as unknown as DataTransfer;
    const drop = (e: Editor, dt: DataTransfer) => e.view.someProp("handleDrop", (f) => f(e.view, { dataTransfer: dt } as unknown as DragEvent, Slice.empty, false));
    const paste = (e: Editor, dt: DataTransfer) => e.view.someProp("handlePaste", (f) => f(e.view, { clipboardData: dt } as unknown as ClipboardEvent, Slice.empty));
    // 안내 상태가 바뀌므로 act 안에서 부르고 결과를 꺼낸다
    const run = (f: () => unknown) => {
      let r: unknown;
      act(() => void (r = f()));
      return r;
    };
    const { editor } = setup(undefined, { upload: true });
    expect(run(() => drop(editor, transfer()))).toBe(true);
    expect(screen.getByRole("alert")).toHaveTextContent("사진은 「사진」 단추로 넣으세요");
    expect(run(() => paste(editor, transfer()))).toBe(true);
    // 웹에서 복사한 사진(파일 + HTML·글자)은 막지 않는다 — HTML 길(parseHTML)이 서버 꼴만 남긴다
    expect(drop(editor, transfer("text/html", "<img src=\"https://evil.example/x.png\">"))).toBeFalsy();
    expect(paste(editor, transfer("text/html", "<p>a</p>"))).toBeFalsy();
    expect(paste(editor, transfer("text/plain", "a"))).toBeFalsy();
    cleanup();
    // 「사진」 단추가 없는 화면도 막는다(쓰던 글을 지킨다). 안내 자리가 없다
    const other = setup().editor;
    expect(run(() => drop(other, transfer()))).toBe(true);
    expect(run(() => paste(other, transfer()))).toBe(true);
    expect(screen.queryByRole("alert")).toBeNull();
  });
});
