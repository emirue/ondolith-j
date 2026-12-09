import { zodResolver } from "@hookform/resolvers/zod";
import { useQueryClient } from "@tanstack/react-query";
import type { Editor } from "@tiptap/react";
import { useEffect, useState } from "react";
import { useForm, type FieldPath } from "react-hook-form";
import { Navigate, useLocation, useNavigate, useParams } from "react-router";
import { z } from "zod";
import { useMe } from "@/features/auth/useMe";
import { PAGE_TEMPLATES, templateOf } from "@/features/page/pageTemplates";
import { api } from "@/shared/api/client";
import type { components } from "@/shared/api/schema";
import { SaveAlert, useSave } from "@/shared/api/useSave";
import { customFieldsSchema, errorSlot, initialValues, slot, toPayload, type FieldValue } from "@/shared/lib/customFields";
import { nameSchema } from "@/shared/lib/siteName";
import { useFocusOnMount } from "@/shared/lib/useFocusOnMount";
import { Button } from "@/shared/ui/button";
import { CustomFieldsForm } from "@/shared/ui/CustomFieldsForm";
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
      const body = { title: values.title, body_html: editor?.getHTML() ?? "", secret: values.secret, ...(Object.keys(fields).length ? { custom_fields: fields } : {}) };
      if (id === undefined) return api.POST("/api/boards/{slug}/posts", { params: { path: { slug } }, body });
      return api.POST("/api/boards/{slug}/posts/{id}", { params: { path: { slug, id } }, body });
    },
    success: "글을 저장했습니다",
    noticePath: (d) => `/board/${slug}/${id ?? d?.id}`,
    onSuccess: (d) => {
      queries.invalidateQueries({ queryKey: id === undefined ? ["boards", slug, "posts"] : ["boards", slug] });
      navigate(`/board/${slug}/${id ?? d?.id}`);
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
  const titleError = form.formState.errors.title?.message ?? save.fieldErrors.title;
  const secretError = save.fieldErrors.secret;
  return (
    <main className={PAGE_TEMPLATES[templateOf(board.skin)].main}>
      <h1 ref={heading} tabIndex={-1} className="mb-4 text-2xl font-semibold outline-none">{id === undefined ? "글쓰기" : "글 수정"}</h1>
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
        <Button type="submit" aria-disabled={save.pending || !editor || undefined} className="aria-disabled:opacity-50">
          {save.pending ? "처리 중…" : "저장"}
        </Button>
      </form>
    </main>
  );
}
