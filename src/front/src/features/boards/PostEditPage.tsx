import { zodResolver } from "@hookform/resolvers/zod";
import { useQueryClient } from "@tanstack/react-query";
import type { Editor } from "@tiptap/react";
import { useEffect, useRef, useState } from "react";
import { useForm, type FieldPath } from "react-hook-form";
import { Navigate, useLocation, useNavigate, useParams } from "react-router";
import { z } from "zod";
import { useMe } from "@/features/auth/useMe";
import { PAGE_TEMPLATES, templateOf } from "@/features/page/pageTemplates";
import { api } from "@/shared/api/client";
import type { components } from "@/shared/api/schema";
import { SaveAlert, useSave } from "@/shared/api/useSave";
import { customFieldsSchema, errorSlot, initialValues, slot, toPayload, type FieldValue } from "@/shared/lib/customFields";
import { formatSize } from "@/shared/lib/fileSize";
import { nameSchema } from "@/shared/lib/siteName";
import { useFocusOnMount } from "@/shared/lib/useFocusOnMount";
import { Button } from "@/shared/ui/button";
import { ConfirmButton } from "@/shared/ui/confirm";
import { CustomFieldsForm } from "@/shared/ui/CustomFieldsForm";
import { Honeypot, trapped } from "@/shared/ui/Honeypot";
import { Turnstile, verified, type Human } from "@/shared/ui/Turnstile";
import { Input } from "@/shared/ui/input";
import { Label } from "@/shared/ui/label";
import { NotFound } from "@/shared/ui/NotFound";
// 정적 import — 이 화면 자체가 App 의 lazy 경계 뒤다. 둘째 경계를 두지 않는다(해석 25)
import { RichEditorField } from "@/shared/ui/RichEditor";
import { useBoard, usePost, validId, validSlug } from "./queries";

const postSchema = z.object({ title: nameSchema(200), secret: z.boolean() });

type PostValues = z.infer<typeof postSchema> & { cf: Record<string, FieldValue> };
type Board = components["schemas"]["PublicBoard"];
type Post = components["schemas"]["PostDetail"];

// 고친 표시(dirty)를 쓰지 않는다 — 떠나기 경고가 없다
const noop = () => {};

type Failed = { name: string; reason: string };
// 서버 RequestSizeLimit.ATTACHMENT_MAX 와 같다
const ATTACHMENT_MAX = 20_971_520;
const TOO_BIG = "파일이 너무 큽니다 (한 파일에 20MB 까지)";
const ACCEPT = ".jpg,.jpeg,.png,.gif,.webp,.pdf,.zip,.txt,.csv";

/**
 * 고른 파일을 차례로 하나씩 올리고 실패만 모은다(해석 18). 동시에 보내지 않는다 — 글당 10개 잠금·시간당 한도를 서로 다투지 않게.
 * 이유는 서버 문구 그대로다(코드 상수 — 요청 값이 섞이지 않는다). 413 은 필터 몸이 달라 화면 문구, 그 밖의 상태는 고정 문구.
 * ponytail: 서버가 본문을 다 읽기 전에 거절하면(404·409·본문 전 422 등) 남은 본문 때문에 연결이 끊겨 「보내지 못했습니다」로 보일 수 있다(추정).
 * 가장 흔한 「너무 큼」은 아래 미리 검사로 막는다. 잦으면 서버가 거절 응답 뒤 본문을 끝까지 버리는 쪽을 잰다
 */
async function uploadAll(slug: string, id: string, files: File[]): Promise<Failed[]> {
  const failed: Failed[] = [];
  for (const file of files) {
    const reason = await uploadOne(slug, id, file);
    if (reason) failed.push({ name: file.name, reason });
  }
  return failed;
}

async function uploadOne(slug: string, id: string, file: File): Promise<string | null> {
  if (file.size > ATTACHMENT_MAX) return TOO_BIG;
  try {
    // 몸통은 파일 바이트 그대로. 이름은 퍼센트 인코딩해 머리로(머리 값은 ASCII 만 된다). 빈 형은 범용 값으로 선언한다(해석 6 — 서버가 422)
    const { error, response } = await api.POST("/api/boards/{slug}/posts/{id}/attachments", {
      params: { path: { slug, id }, header: { "X-File-Name": encodeURIComponent(file.name) } },
      body: file as unknown as string,
      bodySerializer: (b) => b,
      headers: { "Content-Type": file.type || "application/octet-stream" },
    });
    if (response.ok) return null;
    if (response.status === 401) return "로그인이 끝났습니다";
    if (response.status === 413) return TOO_BIG;
    const problem = error as { detail?: unknown; errors?: { name?: unknown } } | undefined;
    const reason = response.status === 422 && typeof problem?.errors?.name === "string" ? problem.errors.name : problem?.detail;
    return [403, 404, 408, 409, 422, 429, 503].includes(response.status) && typeof reason === "string" && reason ? reason : "올리지 못했습니다";
  } catch {
    return "보내지 못했습니다";
  }
}

/**
 * /board/:slug/write(P-205)와 /board/:slug/:id/edit(P-206). 화면 분기는 편의다 — 쓰기 권한·소유·관문·비밀 규칙은 서버가 판정한다.
 * 로그인 전이면 요청 없이 로그인으로(해석 24). 게시판이 없거나 쓸 수 없으면, 수정은 글이 없거나 고칠 수 없으면 「찾을 수 없습니다」.
 */
export function PostEditPage() {
  const { slug = "", id } = useParams();
  const { pathname, search } = useLocation();
  const me = useMe();
  if (!validSlug(slug) || (id !== undefined && !validId(id))) return <NotFound />;
  if (me.isError) return <main className="mx-auto max-w-lg p-6"><p role="alert">글쓰기 화면을 불러오지 못했습니다</p></main>;
  if (!me.data) return null;
  if (!me.data.user) return <Navigate to={`/login?next=${encodeURIComponent(pathname + search)}`} replace />;
  return <PostEdit key={id ?? "new"} slug={slug} id={id} />;
}

function PostEdit({ slug, id }: { slug: string; id?: string }) {
  const board = useBoard(slug);
  const post = usePost(slug, id);
  const b = board.data;
  const p = post.data;
  if (b === null || (b && id === undefined && b.can?.write !== true) || p === null || (p && p.can?.edit !== true)) return <NotFound />;
  if (board.isError || post.isError) return <main className="mx-auto max-w-lg p-6"><p role="alert">글을 불러오지 못했습니다</p></main>;
  if (!b || (id !== undefined && !p)) return null;
  return <PostForm slug={slug} id={id} board={b} post={p ?? undefined} />;
}

/**
 * 본문은 편집기가 쥔다 — 폼 상태에 사본을 두지 않는다(PageEditPage 꼴).
 * 사진은 P-214 로 올린다 — 이 게시판에 쓸 수 있을 때만(수정 화면에서 쓰기 권한을 잃은 작성자에게는 단추가 없다, 해석 18).
 */
function PostForm({ slug, id, board, post }: { slug: string; id?: string; board: Board; post?: Post }) {
  const heading = useFocusOnMount<HTMLHeadingElement>();
  const navigate = useNavigate();
  const queries = useQueryClient();
  const [editor, setEditor] = useState<Editor | null>(null);
  const picker = useRef<HTMLInputElement>(null);
  const trap = useRef<HTMLInputElement>(null);
  const human = useRef<Human>(null);
  const [uploading, setUploading] = useState(false);
  // 올리기 실패는 이번 저장의 결과다. 새 글은 이 수정 화면으로 옮겨 오며 라우터 상태로 넘긴다
  const location = useLocation();
  const [failed, setFailed] = useState<Failed[]>(() => {
    const state = (location.state as { failed?: unknown } | null)?.failed;
    return Array.isArray(state) ? state : [];
  });
  const uploadFailed = useRef<Failed[]>([]);
  // 필드 정의는 폼을 연 때의 사본이다 — 게시판 쿼리가 다시 읽혀도 순번 이름과 값이 어긋나지 않는다(2-C 해석 10)
  const [cf] = useState(() => {
    const defs = board.fields ?? [];
    return { defs, initial: initialValues(defs, post?.custom_fields), schema: postSchema.extend({ cf: customFieldsSchema(defs) }) };
  });
  const form = useForm<PostValues>({
    resolver: zodResolver(cf.schema),
    defaultValues: { title: post?.title ?? "", secret: post?.secret === true, cf: cf.initial },
  });
  // 비밀글 칸: 허용하는 게시판이거나 이미 비밀인 글(해석 11 — 숨겨 false 를 보내면 비밀이 말없이 풀린다)
  const secretField = board.allow_secret === true || post?.secret === true;

  // 수정이면 불러온 본문을 편집기가 뜰 때 싣는다 — 싣기는 고침이 아니다(emitUpdate: false)
  useEffect(() => {
    if (editor && post) editor.commands.setContent(post.body_html ?? "", { emitUpdate: false });
  }, [editor]);

  const save = useSave<PostValues, components["schemas"]["PostCreated"]>({
    send: async (values) => {
      // 고친 필드만 싣고, 없으면 칸 자체를 보내지 않는다 — 손대지 않은 값은 서버 병합이 남긴다(2-C 해석 11)
      const fields = toPayload(cf.defs, values.cf, cf.initial);
      const body = { title: values.title, body_html: editor?.getHTML() ?? "", secret: values.secret, ...(Object.keys(fields).length ? { custom_fields: fields } : {}), ...trapped(trap), ...verified(human) };
      const files = [...(picker.current?.files ?? [])];
      setFailed([]);
      const saved = id === undefined
        ? await api.POST("/api/boards/{slug}/posts", { params: { path: { slug } }, body }).finally(() => human.current?.reset())
        : await api.POST("/api/boards/{slug}/posts/{id}", { params: { path: { slug, id } }, body });
      if (!saved.response.ok || files.length === 0) return saved;
      // 글이 저장된 뒤 올린다 — 이 send 안이라 useSave 의 잠금이 올리기 끝까지 다시 누르기를 막는다
      setUploading(true);
      uploadFailed.current = await uploadAll(slug, id ?? saved.data?.id ?? "", files);
      setUploading(false);
      // 한 번 보낸 파일은 비운다 — 수정 화면에 머물러 다시 저장해도 또 올리지 않게
      if (picker.current) picker.current.value = "";
      return saved;
    },
    success: "글을 저장했습니다",
    noticePath: (d) => `/board/${slug}/${id ?? d?.id}`,
    onSuccess: (d) => {
      const lost = uploadFailed.current;
      uploadFailed.current = [];
      // 수정은 게시판 키 전체 — 머물면 글을 다시 읽어 올린 첨부가 목록에 보인다
      queries.invalidateQueries({ queryKey: id === undefined ? ["boards", slug, "posts"] : ["boards", slug] });
      if (lost.length === 0) navigate(`/board/${slug}/${id ?? d?.id}`);
      else if (id === undefined) navigate(`/board/${slug}/${d?.id}/edit`, { state: { failed: lost } });
      else setFailed(lost);
    },
    // ponytail: 폼에 없는 필드의 오류는 머리 줄로만 — 정의를 다시 읽지 않는다(순번이 어긋난다). 새로 고침하면 쓴 본문을 잃는다. 잦으면 정의 사본을 바꾸며 값을 키로 옮긴다
    focus: (field) => {
      if (field === "body_html") return editor?.commands.focus();
      if (!field.startsWith("custom_fields")) return form.setFocus(field as FieldPath<PostValues>);
      const i = errorSlot(cf.defs, field);
      if (i === null) document.getElementById("cf-error")?.focus();
      else form.setFocus(`cf.${slot(i)}`);
    },
  });

  // 몸통은 파일 바이트 그대로(생성 형은 string — binary). CSRF 헤더는 api 클라이언트가 붙인다
  const upload = board.can?.write === true
    ? (file: File) => api.POST("/api/boards/{slug}/media", { params: { path: { slug } }, body: file as unknown as string, bodySerializer: (b) => b, headers: { "Content-Type": file.type } })
    : undefined;
  const attachable = board.allow_attachments === true && board.can?.write === true;
  const attached = post?.attachments ?? [];
  const titleError = form.formState.errors.title?.message ?? save.fieldErrors.title;
  const secretError = save.fieldErrors.secret;
  return (
    <main className={PAGE_TEMPLATES[templateOf(board.skin)].main}>
      <h1 ref={heading} tabIndex={-1} className="mb-4 text-2xl font-semibold outline-none">{id === undefined ? "글쓰기" : "글 수정"}</h1>
      {/* 이름은 글자로만 */}
      {failed.length > 0 && (
        <div role="alert" className="my-4 rounded-md border border-destructive p-3 text-sm text-destructive [overflow-wrap:anywhere]">
          <p>글은 저장했지만 첨부하지 못한 파일이 있습니다</p>
          <ul className="mt-1 list-disc pl-5">
            {failed.map((f, i) => <li key={i}>{f.name}: {f.reason}</li>)}
          </ul>
        </div>
      )}
      <form onSubmit={editor ? form.handleSubmit(save.save) : (e) => e.preventDefault()} noValidate className="space-y-4">
        <SaveAlert failure={save.failure} focus />
        <div className="space-y-1">
          <Label htmlFor="title">제목</Label>
          <Input id="title" autoComplete="off" aria-invalid={titleError ? true : undefined} aria-describedby={titleError ? "title-error" : undefined} {...form.register("title")} />
          {titleError && <p id="title-error" className="text-sm text-destructive">{titleError}</p>}
        </div>
        {secretField && (
          <div className="space-y-1">
            <div className="flex items-center gap-2">
              <input id="secret" type="checkbox" aria-invalid={secretError ? true : undefined} aria-describedby={secretError ? "secret-error" : undefined} {...form.register("secret")} />
              <Label htmlFor="secret">비밀글</Label>
            </div>
            {secretError && <p id="secret-error" className="text-sm text-destructive">{secretError}</p>}
          </div>
        )}
        <CustomFieldsForm defs={cf.defs} form={form} errors={save.fieldErrors} />
        <RichEditorField onChange={noop} onEditor={setEditor} label="본문" labelId="body_html-label" error={save.fieldErrors.body_html} errorId="body_html-error" upload={upload} />
        {/* 사용자 결정 「주소를 아는 누구나」(1-C 사진 공개 범위) — 비밀글에 넣으면 숨겨진다고 오해하지 않게 */}
        {upload && <p className="text-sm [overflow-wrap:anywhere]">올린 사진은 주소를 아는 누구나 볼 수 있습니다. 비밀글·비공개 게시판에 넣어도 같습니다</p>}
        {attached.length > 0 && (
          <ul aria-label="올린 첨부" className="space-y-1">
            {attached.map((a) => <AttachmentRow key={a.id} slug={slug} postId={id ?? ""} item={a} />)}
          </ul>
        )}
        {attachable && (
          <div className="space-y-1">
            <Label htmlFor="attachments">첨부 파일</Label>
            <input id="attachments" ref={picker} type="file" multiple accept={ACCEPT} className="block max-w-full text-sm" />
          </div>
        )}
        {/* 수정 API 는 숨은 칸을 읽지 않는다(원문 P-205 만) — 같은 폼이라 둔다. Turnstile 은 새 글에만(바깥 요청이라 쓸데없이 싣지 않는다) */}
        <Honeypot inputRef={trap} />
        {id === undefined && <Turnstile handle={human} />}
        <Button type="submit" aria-disabled={save.pending || !editor || undefined} className="aria-disabled:opacity-50">
          {uploading ? "올리는 중…" : save.pending ? "처리 중…" : "저장"}
        </Button>
      </form>
    </main>
  );
}

/** 올린 첨부 한 줄과 「지우기」(자기 첨부 지우기). 확인 단추 하나에 useSave 하나(ConfirmButton). */
function AttachmentRow({ slug, postId, item }: { slug: string; postId: string; item: components["schemas"]["AttachmentItem"] }) {
  const queries = useQueryClient();
  const nameId = `attachment-${item.id}`;
  const remove = useSave({
    send: () => api.POST("/api/attachments/{id}/delete", { params: { path: { id: item.id ?? "" } } }),
    success: "첨부를 지웠습니다",
    onSuccess: () => queries.invalidateQueries({ queryKey: ["boards", slug, "post", postId] }),
  });
  return (
    <li className="flex flex-wrap items-center gap-x-3 gap-y-1">
      <span id={nameId} className="min-w-0 [overflow-wrap:anywhere]">{item.name}</span>
      <span className="text-sm">{formatSize(item.size ?? 0)}</span>
      <ConfirmButton label="지우기" title="첨부를 지울까요?" description="이 파일을 지웁니다. 되돌릴 수 없습니다" destructive save={remove} values={null} describedBy={nameId} />
    </li>
  );
}
