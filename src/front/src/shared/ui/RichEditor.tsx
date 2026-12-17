import { Image } from "@tiptap/extension-image";
import { Link } from "@tiptap/extension-link";
import { OrderedList } from "@tiptap/extension-list";
import { GapCursor } from "@tiptap/pm/gapcursor";
import { NodeSelection, Selection } from "@tiptap/pm/state";
import { EditorContent, Node, useEditor, useEditorState, type Attributes, type Editor, type Extensions } from "@tiptap/react";
import { StarterKit } from "@tiptap/starter-kit";
import { useEffect, useId, useRef, useState, type ChangeEvent } from "react";
import { useLocation } from "react-router";
import { SaveAlert, type SaveFailure } from "@/shared/api/useSave";
import { linkHref } from "@/shared/lib/linkHref";
import { LABEL_BAD, readBlock } from "@/shared/ui/KakaoMap";
import { MapPicker } from "@/shared/ui/MapPicker";
import { Button } from "@/shared/ui/button";
import { Input } from "@/shared/ui/input";
import { Label } from "@/shared/ui/label";

// 서버 RichText.MEDIA 와 같다(전체 일치, 플래그 없음)
const MEDIA = /^\/api\/media\/[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/;

// 사진(1-C3 스펙 8.1). 서버 꼴 주소만 노드가 된다 — 붙여넣은 외부 주소 사진이 관리자 브라우저에서 요청되지 않게
const MediaImage = Image.extend({
  // 속성을 src·alt 둘로. < 나 > 가 든 alt 는 서버가 지우므로 읽을 때 버린다(계획 「다르게 정한 것」 9)
  addAttributes() {
    return {
      src: (this.parent?.() as Attributes).src,
      alt: {
        ...(this.parent?.() as Attributes).alt,
        parseHTML: (el: HTMLElement) => {
          const v = el.getAttribute("alt");
          return v !== null && /[<>]/.test(v) ? null : v;
        },
      },
    };
  },
  // getAttrs 가 false 면 규칙 실패, null 이면 속성은 addAttributes 가 읽는다(prosemirror-model matchTag)
  parseHTML() {
    return [{ tag: "img[src]", getAttrs: (el: HTMLElement) => MEDIA.test(el.getAttribute("src") ?? "") && null }];
  },
  // 마크다운 ![a](url) 은 아무 주소의 사진을 만든다 — 사진은 단추로만 넣는다
  addInputRules() {
    return [];
  },
}).configure({ inline: false, allowBase64: false, resize: false });

/**
 * 지도 블록(6-H, FR-716). 빈 원자 노드이고 값은 HTML 의 글자 그대로 둔다(좌표 "37.5665000" 이 숫자로 바뀌어 저장할 때마다 본문이 바뀌지 않게).
 * 꼴·범위가 틀린 블록은 노드가 되지 않고(서버도 블록째 지운다), 이름만 틀리면 이름만 버린다. 속성 차례는 서버 출력과 같다(editor.json E23).
 * 편집기 안에서는 빈 요소라 CSS(index.css)가 이름을 보인다
 */
const KakaoMap = Node.create({
  name: "kakaoMap",
  group: "block",
  atom: true,
  addAttributes() {
    const data = (name: string, ok: (v: string) => boolean = () => true) => ({
      default: null,
      parseHTML: (el: HTMLElement) => {
        const v = el.getAttribute(`data-${name}`);
        return v !== null && ok(v) ? v : null;
      },
      renderHTML: (attrs: Record<string, unknown>) => ({ [`data-${name}`]: attrs[name] }),
    });
    return {
      map: data("map"),
      lat: data("lat"),
      lng: data("lng"),
      zoom: data("zoom"),
      label: data("label", (v) => v.length >= 1 && v.length <= 100 && !LABEL_BAD.test(v)),
    };
  },
  parseHTML() {
    return [{ tag: "div[data-map]", getAttrs: (el: HTMLElement) => readBlock(el) !== null && null }];
  },
  renderHTML({ HTMLAttributes }) {
    return ["div", HTMLAttributes];
  },
});

/**
 * 확장 = 서버 허용 목록과 같은 노드·마크·속성만(1-C2 스펙 3.1 대조표). 짝 시험이 같은 값을 가져다 쓴다.
 * 편집기는 방어가 아니다 — 방어는 서버 정화 두 번 + DOMPurify + CSP 다. 맞추는 이유는 「저장하면 내가 쓴 그대로」.
 * injectCSS 는 기본값(true): style-src 'unsafe-inline' 아래라 위반이 없다.
 * ponytail: style-src 에서 'unsafe-inline' 을 뺄 때 injectCSS: false 로 하고 @tiptap/core 의 기본 CSS 를 index.css 로 옮긴다(스펙 3.4)
 */
export const EXTENSIONS: Extensions = [
  StarterKit.configure({
    link: false,
    orderedList: false,
    code: false,
    codeBlock: false,
    strike: false,
    underline: false,
    horizontalRule: false,
    // 끝이 문단이 아닌 본문을 열고 아무 트랜잭션이나 나면 빈 <p></p> 가 붙는다 — 열고 저장만 해도 본문이 바뀐다
    trailingNode: false,
    heading: { levels: [2, 3] },
  }),
  // 속성을 href 하나로 — 붙여넣은 title·class·target·rel 이 출력에 남지 않게(서버가 지워 저장할 때마다 본문이 바뀐다)
  Link.extend({ addAttributes() { return { href: (this.parent?.() as Attributes).href }; } }).configure({
    isAllowedUri: (url) => linkHref(url) !== null,
    autolink: false,
    linkOnPaste: false,
    openOnClick: false,
    HTMLAttributes: { target: null, rel: null },
  }),
  // 속성을 start 하나로. 서버 규칙(^[0-9]{1,6}$)이 아니면 1 — renderHTML 이 1 이면 뺀다
  OrderedList.extend({
    addAttributes() {
      return {
        start: {
          default: 1,
          parseHTML: (el: HTMLElement) => {
            const v = el.getAttribute("start");
            return v !== null && /^[0-9]{1,6}$/.test(v) ? Number(v) : 1;
          },
        },
      };
    },
  }),
  MediaImage,
  KakaoMap,
];

// 올리기 편의 검사(1-C3 스펙 8.2) — 방어는 서버다. 문구는 서버 3.1 표와 같다
const PHOTO_TYPES = ["image/jpeg", "image/png"];
const PHOTO_MAX = 10_485_760;
const TOO_BIG = "사진이 너무 큽니다 (한 장에 10MB 까지)";
const UPLOAD_FAILED = "사진을 올리지 못했습니다. 다시 시도하세요";

/**
 * 사진 한 장을 올리는 함수 — openapi-fetch 결과 그대로(해석 17). 경로는 부르는 화면에만 둔다: 관리 편집은 A-310, 공개 쓰기는 P-214.
 * 이 파일에 경로 글자를 두면 공개 쓰기 chunk 에 관리자 올리기 경로가 실린다(2-B 해석 18). 부르는 쪽은 `import type` 으로만 가져온다.
 */
export type PhotoUpload = (file: File) => Promise<{ data?: { url?: string }; error?: unknown; response: Response }>;

/** 편집기를 만든다. content 는 처음 한 번만 싣는다. */
export function useRichEditor(content: string, onChange?: () => void): Editor | null {
  return useEditor({ extensions: EXTENSIONS, content, onUpdate: onChange });
}

/**
 * 본문 편집기: 라벨, 도구 막대(스펙 3.3), 링크 입력 칸, 편집 영역. 라벨을 누르면 편집기에 초점.
 * upload 가 있으면 「사진」 단추와 대체 글 칸(1-C3 스펙 8.2·8.3). 올리는 동안 편집기를 잠그지 않는다 — 쓰던 글이 남는다(1-C2 I-2).
 * 응답 처리(401 로그인 링크·413 문구·서버 detail)는 이 파일 한 곳이다. 요청 경로는 부르는 화면이 정한다(S-22).
 */
export function RichEditor({ editor, label, labelId, error, errorId, upload }: { editor: Editor | null; label: string; labelId: string; error?: string; errorId?: string; upload?: PhotoUpload }) {
  const state = useEditorState({
    editor,
    selector: ({ editor: e }) => e && {
      bold: e.isActive("bold"),
      italic: e.isActive("italic"),
      h2: e.isActive("heading", { level: 2 }),
      h3: e.isActive("heading", { level: 3 }),
      bullet: e.isActive("bulletList"),
      ordered: e.isActive("orderedList"),
      quote: e.isActive("blockquote"),
      link: e.isActive("link"),
    },
  });
  const linkId = useId();
  const linkInput = useRef<HTMLInputElement>(null);
  const [url, setUrl] = useState("");
  // 매번 새 객체 — 같은 문구로 다시 실패해도 초점 effect 가 돈다
  const [linkError, setLinkError] = useState<{ message: string } | null>(null);
  const location = useLocation();
  const fileInput = useRef<HTMLInputElement>(null);
  const photoButton = useRef<HTMLButtonElement>(null);
  const altId = useId();
  const altInput = useRef<HTMLInputElement>(null);
  const [altError, setAltError] = useState<{ message: string } | null>(null);
  // 같은 틱의 두 번째 고름은 다시 그리기 전이라 상태로 막지 못한다 — 동기 잠금(useSave 와 같은 꼴)
  const uploading = useRef(false);
  const [busy, setBusy] = useState(false);
  const [photoFailure, setPhotoFailure] = useState<SaveFailure | null>(null);
  const mapButton = useRef<HTMLButtonElement>(null);
  const [mapOpen, setMapOpen] = useState(false);

  // 편집 영역 속성(role="textbox" 는 Tiptap 이 늘 단다)
  useEffect(() => {
    // 파일만 든 끌어 놓기·붙여넣기(스크린숏 등)는 막는다(1-C3 스펙 8.4). 막지 않으면 Chrome 이 붙여넣기 받이(붙은 div)에
    // data: 사진을 넣어 img-src 위반이 난다(E2E). 「사진」 단추가 없는 화면도 막는다 — 안내 자리는 upload 가 있을 때만 그려진다
    const onlyFiles = (dt: DataTransfer | null | undefined) => {
      if (!dt?.files.length || dt.getData("text/html") || dt.getData("text/plain")) return false;
      setPhotoFailure({ message: "사진은 「사진」 단추로 넣으세요" });
      return true;
    };
    editor?.setOptions({
      editorProps: {
        attributes: {
          "aria-multiline": "true",
          "aria-labelledby": labelId,
          ...(error ? { "aria-invalid": "true", "aria-describedby": errorId ?? "" } : {}),
        },
        handleDrop: (_view, event) => onlyFiles(event.dataTransfer),
        handlePaste: (_view, event) => onlyFiles(event.clipboardData),
      },
    });
  }, [editor, labelId, error, errorId]);

  // 오류를 그린 뒤에 초점을 옮긴다 — 칸에 aria-describedby 가 붙은 다음이라야 오류를 읽는다
  useEffect(() => {
    if (linkError) linkInput.current?.focus();
  }, [linkError]);
  useEffect(() => {
    if (altError) altInput.current?.focus();
  }, [altError]);

  if (!editor || !state) return null;

  const tools: [string, boolean, () => void][] = [
    ["굵게", state.bold, () => editor.chain().focus().toggleBold().run()],
    ["기울임", state.italic, () => editor.chain().focus().toggleItalic().run()],
    ["제목 2", state.h2, () => editor.chain().focus().toggleHeading({ level: 2 }).run()],
    ["제목 3", state.h3, () => editor.chain().focus().toggleHeading({ level: 3 }).run()],
    ["글머리 목록", state.bullet, () => editor.chain().focus().toggleBulletList().run()],
    ["번호 목록", state.ordered, () => editor.chain().focus().toggleOrderedList().run()],
    ["인용", state.quote, () => editor.chain().focus().toggleBlockquote().run()],
    ["링크", state.link, () => linkInput.current?.focus()],
  ];

  const apply = () => {
    if (editor.state.selection.empty) return setLinkError({ message: "링크로 만들 글자를 먼저 고르세요" });
    if (linkHref(url) === null) return setLinkError({ message: "사용할 수 없는 링크입니다" });
    setLinkError(null);
    // 저장값은 입력한 문자열 그대로(서버 LinkCheck 가 같은 문자열을 보게)
    editor.chain().focus().extendMarkRange("link").setLink({ href: url }).run();
  };

  // 대체 글 칸의 지금 값. < 나 > 가 있으면 칸 오류이고 false — 서버가 그런 alt 를 지운다(스펙 7절). 빈 값은 null(alt 를 내지 않는다)
  const altValue = (): string | null | false => {
    const v = altInput.current?.value ?? "";
    if (/[<>]/.test(v)) {
      setAltError({ message: "대체 글에는 < 와 > 를 쓸 수 없습니다" });
      return false;
    }
    setAltError(null);
    return v || null;
  };

  const applyAlt = () => {
    // 고른 사진 하나만 — 글자 범위 선택이면 updateAttributes 가 범위 안의 사진을 모두 바꾼다
    const { selection } = editor.state;
    if (!(selection instanceof NodeSelection && selection.node.type.name === "image")) return setAltError({ message: "대체 글을 넣을 사진을 먼저 고르세요" });
    const alt = altValue();
    if (alt === false) return;
    editor.chain().focus().updateAttributes("image", { alt }).run();
  };

  const pick = async (e: ChangeEvent<HTMLInputElement>) => {
    const file = e.target.files?.[0];
    // 바로 비운다 — 값이 남으면 같은 파일을 다시 골라도 change 가 나지 않는다(Review Focus 3)
    e.target.value = "";
    if (!file || !upload || uploading.current) return;
    setPhotoFailure(null);
    if (!PHOTO_TYPES.includes(file.type)) return setPhotoFailure({ message: "jpg·png 사진만 올릴 수 있습니다" });
    if (file.size > PHOTO_MAX) return setPhotoFailure({ message: TOO_BIG });
    if (altValue() === false) return;
    uploading.current = true;
    setBusy(true);
    try {
      const { data, error: problem, response } = await upload(file);
      const src = data?.url ?? "";
      if (response.ok && MEDIA.test(src)) {
        // 서버가 준 주소만 넣는다. 대체 글은 응답 때의 칸 값
        const alt = altValue();
        // 올리는 동안 다른 칸(제목 등)에서 치던 입력을 끌어오지 않게 — 초점이 「사진」 단추(Chrome 은 고르기 창이 닫히면 돌아온다)·
        // 어디에도 없음(macOS Safari·Firefox 는 단추에 초점을 주지 않는다)·편집기일 때만 편집기로(최종 검토 I-3. 편집기에 이미
        // 있으면 focus 는 아무 일도 하지 않는다)
        const active = document.activeElement;
        const refocus = !active || active === document.body || active === photoButton.current || editor.view.hasFocus();
        // 고른 글을 사진으로 바꾸지 않게 선택을 접어 그 뒤에 넣는다(m-2). 넣은 사진이 노드 선택으로 남으면 다음 사진·글자가
        // 그 사진을 바꾼다(C-1) — 커서를 사진 뒤로. 뒤가 글 블록이면 그 첫머리, 문서 끝·사진이면 gap cursor(본문은 바꾸지 않는다)
        editor.chain()
          .insertContentAt(editor.state.selection.to, { type: "image", attrs: { src, alt: alt || null } })
          .command(({ tr }) => {
            if (tr.selection instanceof NodeSelection) {
              const $after = tr.doc.resolve(tr.selection.to);
              const next = $after.nodeAfter;
              tr.setSelection(!next || next.isAtom ? new GapCursor($after) : Selection.near($after, 1));
            }
            return true;
          })
          .run();
        if (refocus) editor.commands.focus();
        if (alt !== false && altInput.current) altInput.current.value = "";
      } else if (response.status === 401) {
        // useSave 의 401 과 같은 값 — 새 탭 로그인 링크, 이 탭의 글이 남는다
        setPhotoFailure({ message: "로그인이 끝났습니다", login: `/login?next=${encodeURIComponent(location.pathname + location.search)}` });
      } else {
        // 서버 detail 은 코드 상수 문구다. 413 은 필터 문구가 섞여 화면 문구로 바꾼다
        const detail = (problem as { detail?: unknown } | undefined)?.detail;
        setPhotoFailure({ message: response.status === 413 ? TOO_BIG : typeof detail === "string" && detail ? detail : UPLOAD_FAILED });
      }
    } catch {
      setPhotoFailure({ message: UPLOAD_FAILED });
    } finally {
      uploading.current = false;
      setBusy(false);
    }
  };

  return (
    <div className="space-y-2">
      <Label id={labelId} onClick={() => editor.commands.focus()}>{label}</Label>
      <div role="toolbar" aria-label="서식" className="flex flex-wrap gap-1">
        {tools.map(([name, pressed, run]) => (
          <Button key={name} type="button" variant={pressed ? "default" : "outline"} size="sm" aria-pressed={pressed} onClick={run}>{name}</Button>
        ))}
        {upload && (
          <Button ref={photoButton} type="button" variant="outline" size="sm" aria-disabled={busy || undefined} className="aria-disabled:opacity-50" onClick={() => uploading.current || fileInput.current?.click()}>
            {busy ? "올리는 중…" : "사진"}
          </Button>
        )}
        <Button ref={mapButton} type="button" variant="outline" size="sm" aria-expanded={mapOpen} onClick={() => setMapOpen(!mapOpen)}>지도 넣기</Button>
      </div>
      {mapOpen && (
        <MapPicker
          insert={(attrs) => {
            setMapOpen(false);
            editor.chain().focus().insertContent({ type: "kakaoMap", attrs }).run();
          }}
          onClose={() => {
            setMapOpen(false);
            mapButton.current?.focus();
          }}
        />
      )}
      <div className="flex items-end gap-2">
        <div className="flex-1 space-y-1">
          <Label htmlFor={linkId}>링크 주소</Label>
          <Input
            id={linkId}
            ref={linkInput}
            value={url}
            autoComplete="off"
            aria-invalid={linkError ? true : undefined}
            aria-describedby={linkError ? `${linkId}-error` : undefined}
            onChange={(e) => setUrl(e.target.value)}
            // 칸이 페이지 폼 안이다 — Enter 가 페이지를 저장하지 않고 링크를 적용하게
            onKeyDown={(e) => {
              if (e.key === "Enter") {
                e.preventDefault();
                apply();
              }
            }}
          />
        </div>
        <Button type="button" variant="outline" size="sm" onClick={apply}>적용</Button>
        <Button type="button" variant="outline" size="sm" onClick={() => editor.chain().focus().extendMarkRange("link").unsetLink().run()}>링크 빼기</Button>
      </div>
      {linkError && <p id={`${linkId}-error`} className="text-sm text-destructive">{linkError.message}</p>}
      {upload && (
        <>
          <input ref={fileInput} type="file" accept="image/jpeg,image/png" aria-label="사진 파일" hidden onChange={pick} />
          <div className="flex items-end gap-2">
            <div className="flex-1 space-y-1">
              <Label htmlFor={altId}>대체 글</Label>
              <Input
                id={altId}
                ref={altInput}
                autoComplete="off"
                aria-invalid={altError ? true : undefined}
                aria-describedby={altError ? `${altId}-error` : undefined}
                // 칸이 페이지 폼 안이다 — Enter 가 페이지를 저장하지 않고 대체 글을 적용하게
                onKeyDown={(e) => {
                  if (e.key === "Enter") {
                    e.preventDefault();
                    applyAlt();
                  }
                }}
              />
            </div>
            <Button type="button" variant="outline" size="sm" onClick={applyAlt}>대체 글 적용</Button>
          </div>
          {altError && <p id={`${altId}-error`} className="text-sm text-destructive">{altError.message}</p>}
          <SaveAlert failure={photoFailure} />
        </>
      )}
      <EditorContent editor={editor} className="rounded-lg border border-input p-3 [&_.ProseMirror]:min-h-40 [&_.ProseMirror]:outline-none" />
      {error && <p id={errorId} className="text-sm text-destructive">{error}</p>}
    </div>
  );
}

/**
 * 편집기를 만들어 그리고 부모에게 알린다 — 부모(PageEditPage)가 이 파일을 정적으로 불러오지 않아도 되게(둘째 코드 분할 경계, 1-D3 스펙 7절).
 * 올라가면 onEditor(editor), 내려가면 onEditor(null). 본문은 부모가 onEditor 로 받은 편집기에 싣는다.
 */
export function RichEditorField({ onChange, onEditor, ...props }: Omit<Parameters<typeof RichEditor>[0], "editor"> & { onChange: () => void; onEditor: (editor: Editor | null) => void }) {
  const editor = useRichEditor("", onChange);
  // useEditor 는 만든 편집기를 1ms 안에 올리지 못하면 부수고 새로 만든다 — 효과가 도는 때 첫 그림의 편집기가 이미 부서졌을 수 있다. 살아 있는 것만 알린다
  useEffect(() => {
    onEditor(editor && !editor.isDestroyed ? editor : null);
    return () => onEditor(null);
  }, [editor, onEditor]);
  return <RichEditor editor={editor} {...props} />;
}
