import { zodResolver } from "@hookform/resolvers/zod";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import type { Editor } from "@tiptap/react";
import { lazy, Suspense, useEffect, useId, useRef, useState } from "react";
import { useForm, type FieldPath } from "react-hook-form";
import { useNavigate, useParams } from "react-router";
import { z } from "zod";
import { useMe } from "@/features/auth/useMe";
import { api } from "@/shared/api/client";
import { PAGE_TEMPLATE_KEYS, PAGE_TEMPLATES, templateOf } from "@/features/page/pageTemplates";
import { LoadError, LoadFailure } from "@/shared/api/load";
import type { components } from "@/shared/api/schema";
import { SaveAlert, useSave } from "@/shared/api/useSave";
import { nameSchema } from "@/shared/lib/siteName";
import { useFocusOnMount } from "@/shared/lib/useFocusOnMount";
import { Button } from "@/shared/ui/button";
import { ConfirmButton } from "@/shared/ui/confirm";
import { Input } from "@/shared/ui/input";
import { Label } from "@/shared/ui/label";
import { RichHtml } from "@/shared/ui/RichHtml";

// 편집기(Tiptap)는 둘째 코드 분할 경계 — AdminGate chunk 가 500 kB 경고 아래에 남게(1-D3 스펙 7절, 결정 15). 옛 chunk 가 404 면 같은 꼴의 대체 문구(1-C4 Task 7)
const RichEditorField = lazy(() =>
  import("@/shared/ui/RichEditor").then((m) => ({ default: m.RichEditorField })).catch(() => ({ default: () => <p role="alert" className="text-sm text-destructive">편집기를 불러오지 못했습니다. 새로 고침하세요</p> })),
);

// 서버 Slug.error 와 같은 규칙·문구. 예약어는 서버 422 가 알린다(목록을 프런트에 두지 않는다)
const pageSchema = z.object({
  title: nameSchema(200),
  slug: z.string().min(1, "필수입니다").max(100, "100자 이하").regex(/^[a-z0-9][a-z0-9-]*$/, "소문자·숫자·하이픈만 쓸 수 있습니다"),
  template: z.enum(PAGE_TEMPLATE_KEYS),
});

type PageValues = z.infer<typeof pageSchema>;
type PageDetail = components["schemas"]["PageDetail"];
/** 상세·목록을 다시 읽는다. 내 동작의 send 가 기다린다 — 다시 읽는 동안은 그 단추의 pending 이 막는다. */
type Refresh = () => Promise<unknown>;
/** 칸과 본문의 지금 값. 저장을 보낸 순간의 것과 응답 뒤의 것을 견준다(I-2). */
type Snapshot = PageValues & { body: string };
const same = (a: Snapshot | null, b: Snapshot) => a !== null && a.title === b.title && a.slug === b.slug && a.template === b.template && a.body === b.body;

/**
 * 작성 201 을 기다리는 동안 더 쓴 값 — 상세로 옮기면 다시 마운트되므로 메모리로 한 번 넘긴다(주소 state 는 새로고침에도 남는다).
 * ponytail: 값만 넘긴다. 캐럿 위치와 그 순간 조합 중이던 글자는 다시 마운트로 끊긴다. 작성 뒤 옮기지 않는 화면이 되면 지운다.
 */
let carried: (Snapshot & { id: string }) | null = null;

/**
 * /admin/pages/new(A-302 작성)와 /admin/pages/:id(A-302 수정 + A-303 단추).
 * 두 라우트가 같은 부품이라 id 마다 새로 마운트한다 — 작성 201 뒤 옮겨도 작성 때의 dirty·편집기가 남지 않게.
 */
export function PageEditPage() {
  const { id } = useParams();
  return <PageEdit key={id ?? "new"} id={id} />;
}

/**
 * 본문은 편집기가 쥔다 — 폼 상태에 사본을 두지 않는다(스펙 3.4).
 * 수정이면 「지금 폼에 실린 응답」(loaded)이 상태·단추·미리보기·발행의 updated_at 을 모두 정한다. 상세 응답의 updated_at 이 바뀌면
 * 그 응답으로 다시 채우되 고치는 중(dirty)이면 채우지 않는다(스펙 7.3, I-2). 상세는 창 초점으로 다시 읽지 않는다 — 다시 읽기는 내 동작 뒤에만.
 * 저장할 수 없으면(page.update 없음, 또는 발행본인데 page.publish 없음) 편집기 대신 RichHtml 로 그린다(16절 2).
 */
function PageEdit({ id }: { id?: string }) {
  const heading = useFocusOnMount<HTMLHeadingElement>();
  const navigate = useNavigate();
  const queries = useQueryClient();
  const can = useMe().data?.can;
  const detail = useQuery({
    queryKey: ["admin", "page", id],
    enabled: id !== undefined,
    // 떠나면 지운다 — 로그아웃 뒤 같은 탭의 다른 계정에게 앞 사람의 초안이 응답 전에 보이지 않게
    gcTime: 0,
    // 다른 탭에 다녀온 사이(또는 네트워크가 다시 이어진 사이) 남이 고친 본문이 알림 없이 실리면 새 updated_at 으로 발행이 409 를 비켜 간다
    refetchOnWindowFocus: false,
    refetchOnReconnect: false,
    queryFn: async () => {
      const { data, response } = await api.GET("/api/admin/pages/{id}", { params: { path: { id: id ?? "" } } });
      if (!response.ok || !data) throw new LoadError(response.status);
      return data;
    },
  });
  const [loaded, setLoaded] = useState<PageDetail | null>(null);
  const [touched, setTouched] = useState(false);
  // 편집기는 뜬 뒤에야 있다(lazy). 그동안은 null — 저장을 막고 상세 본문은 편집기가 뜰 때 실린다
  const [editor, setEditor] = useState<Editor | null>(null);
  const [carriedBody, setCarriedBody] = useState<string | null>(null);
  const form = useForm<PageValues>({ resolver: zodResolver(pageSchema), defaultValues: { title: "", slug: "", template: "default" } });
  // isDirty 는 렌더에서 읽어야 react-hook-form 이 구독한다
  const dirty = form.formState.isDirty || touched;
  const now = (): Snapshot => ({ ...form.getValues(), body: editor?.getHTML() ?? "" });
  const sent = useRef<Snapshot | null>(null);
  // 넘겨받은 값은 마운트 때 꺼내고 모듈 변수는 비운다 — 상세가 실리기 전에 떠나도(메뉴·로그아웃) 다음에 같은 id 에 남지 않게
  const [carry, setCarry] = useState(() => (carried?.id === id ? carried : null));
  useEffect(() => {
    if (carried?.id === id) carried = null;
  }, [id]);

  // 다시 채우기. dirty 가 풀릴 때도 다시 본다 — 저장의 새 응답은 dirty 가 켜진 동안 온다
  const data = detail.data;
  useEffect(() => {
    if (!data || dirty || data.updated_at === loaded?.updated_at) return;
    setLoaded(data);
    form.reset({ title: data.title ?? "", slug: data.slug ?? "", template: templateOf(data.template) });
    // emitUpdate: false — 싣기는 고침이 아니다(onUpdate 를 내지 않아 dirty 가 켜지지 않는다, @tiptap/core setContent.ts)
    editor?.commands.setContent(data.body_html ?? "", { emitUpdate: false });
    // 작성 201 을 기다리는 동안 더 쓴 것 — 고친 것으로 싣는다(dirty). 본문은 편집기가 뜬 뒤에 싣는다(아래 effect)
    const c = carry;
    if (!c) return;
    setCarry(null);
    form.setValue("title", c.title, { shouldDirty: true });
    form.setValue("slug", c.slug, { shouldDirty: true });
    form.setValue("template", c.template, { shouldDirty: true });
    setCarriedBody(c.body);
  }, [data, editor, dirty]);

  // 편집기가 상세 응답보다 늦게 떴으면 그 응답의 본문을 싣는다. 응답이 늦으면 위 effect 가 싣는다
  // ponytail: 저장 권한이 중간에 바뀌어 편집기가 내려갔다 다시 뜨면 고치던 본문이 loaded 본문으로 돌아간다. 권한이 화면 중에 바뀌는 흐름이 생기면 본문을 폼 밖에 보관한다
  useEffect(() => {
    if (!editor || !loaded) return;
    editor.commands.setContent(loaded.body_html ?? "", { emitUpdate: false });
    if (carriedBody !== null && carriedBody !== editor.getHTML()) editor.commands.setContent(carriedBody);
    setCarriedBody(null);
  }, [editor]);

  // I-4: 저장하지 않은 수정이 있으면 탭을 닫거나 새로고침할 때 묻는다. 앱 안 메뉴 이동은 묻지 않는다 — 선언형 BrowserRouter 라 useBlocker 가 없다
  useEffect(() => {
    if (!dirty) return;
    const ask = (e: BeforeUnloadEvent) => e.preventDefault();
    window.addEventListener("beforeunload", ask);
    return () => window.removeEventListener("beforeunload", ask);
  }, [dirty]);

  // 발행·발행 취소가 성공하면 연 단추가 다른 단추로 바뀌어 초점 돌릴 곳이 없다 — 다시 읽은 화면을 그린 뒤 h2 로(UserDetailPage 와 같다)
  const lost = useRef(false);
  useEffect(() => {
    if (!lost.current) return;
    lost.current = false;
    heading.current?.focus();
  }, [detail.dataUpdatedAt]);

  const refresh: Refresh = () =>
    Promise.all([queries.invalidateQueries({ queryKey: ["admin", "page", id] }), queries.invalidateQueries({ queryKey: ["admin", "pages"] })]);

  const save = useSave<PageValues, components["schemas"]["Created"]>({
    send: async (values) => {
      // 칸 값은 다듬기(nameSchema) 전의 것으로 둔다 — 응답 뒤 칸과 견준다
      sent.current = now();
      const body = { ...values, body_html: sent.current.body };
      if (id === undefined) return api.POST("/api/admin/pages", { body });
      const r = await api.POST("/api/admin/pages/{id}", { params: { path: { id } }, body });
      if (r.response.ok) await refresh();
      return r;
    },
    success: id === undefined ? "페이지를 만들었습니다" : "저장했습니다",
    noticePath: id === undefined ? (d) => `/admin/pages/${d?.id}` : undefined,
    onSuccess: (d) => {
      // I-2: 응답을 기다리는 동안 더 썼으면 dirty 를 그대로 둔다 — 다시 채우기가 더 쓴 글자를 덮지 않게(편집기는 잠그지 않는다 — 조합 중 IME)
      const unchanged = same(sent.current, now());
      if (id !== undefined) {
        if (!unchanged) return;
        // 새 응답은 이미 왔다 — dirty 를 지우면 다시 채우기가 그 응답으로 채운다
        setTouched(false);
        form.reset(form.getValues());
        return;
      }
      queries.invalidateQueries({ queryKey: ["admin", "pages"] });
      // 새 초안을 고칠 수 있을 때만 — page.update 가 없으면 상세가 렌더러라 실을 곳이 없다
      if (!unchanged && d?.id && can?.["page.update"] === true) carried = { id: d.id, ...now() };
      navigate(`/admin/pages/${d?.id}`);
    },
    focus: (field) => (field === "body_html" ? editor?.commands.focus() : form.setFocus(field as FieldPath<PageValues>)),
  });

  const title = id === undefined ? "새 페이지" : "페이지 편집";
  const head = <h2 ref={heading} tabIndex={-1} className="mb-4 text-xl font-semibold outline-none">{title}</h2>;
  if (id !== undefined && !loaded) {
    return (
      <>
        {head}
        {detail.isError && <LoadFailure error={detail.error} failed="페이지를 불러오지 못했습니다" />}
      </>
    );
  }

  // 상태(와 그것이 고르는 단추)는 가장 최근 응답을 따른다 — 고치는 중에 발행을 취소하면 다시 채우지 않아도 화면이 서버와 맞게.
  // 고칠 내용·미리보기·발행의 updated_at 은 loaded 그대로다(발행은 고치는 중에 막힌다)
  const published = data?.status === "published";
  const publisher = can?.["page.publish"] === true;
  const canSave = id === undefined || (can?.["page.update"] === true && (!published || publisher));
  const errors = form.formState.errors;
  const templateError = errors.template?.message ?? save.fieldErrors.template;
  const field = (name: FieldPath<PageValues>, label: string) => {
    const error = errors[name]?.message ?? save.fieldErrors[name];
    return (
      <div className="space-y-1">
        <Label htmlFor={name}>{label}</Label>
        <Input id={name} autoComplete="off" aria-invalid={error ? true : undefined} aria-describedby={error ? `${name}-error` : undefined} {...form.register(name)} />
        {error && <p id={`${name}-error`} className="text-sm text-destructive">{error}</p>}
      </div>
    );
  };
  return (
    <>
      {head}
      {loaded && (
        <dl className="mb-4 grid grid-cols-[auto_1fr] gap-x-4 gap-y-1 text-sm">
          {!canSave && (
            <>
              <dt>제목</dt>
              <dd>{loaded.title}</dd>
              <dt>주소</dt>
              <dd>/{loaded.slug}</dd>
            </>
          )}
          <dt>상태</dt>
          <dd>{published ? "발행" : "초안"}</dd>
        </dl>
      )}
      {canSave ? (
        <form onSubmit={editor ? form.handleSubmit(save.save) : (e) => e.preventDefault()} noValidate className="max-w-2xl space-y-4">
          <SaveAlert failure={save.failure} />
          {field("title", "제목")}
          {field("slug", "주소")}
          <div className="space-y-1">
            <Label htmlFor="template">페이지 모양</Label>
            <select
              id="template"
              className="h-8 w-full rounded-lg border border-input bg-transparent px-2.5 text-base md:text-sm"
              aria-invalid={templateError ? true : undefined}
              aria-describedby={templateError ? "template-error" : undefined}
              {...form.register("template")}
            >
              {PAGE_TEMPLATE_KEYS.map((key) => (
                <option key={key} value={key}>{PAGE_TEMPLATES[key].label}</option>
              ))}
            </select>
            {templateError && <p id="template-error" className="text-sm text-destructive">{templateError}</p>}
          </div>
          <Suspense fallback={<div aria-busy="true" className="min-h-64" />}>
            <RichEditorField
              onChange={() => setTouched(true)}
              onEditor={setEditor}
              label="본문"
              labelId="body_html-label"
              error={save.fieldErrors.body_html}
              errorId="body_html-error"
              // A-310. 몸통은 파일 바이트 그대로(생성 형은 string — binary). CSRF 헤더는 api 클라이언트가 붙인다
              upload={can?.["page.update"] === true ? (file) => api.POST("/api/admin/pages/media", { body: file as unknown as string, bodySerializer: (b) => b, headers: { "Content-Type": file.type } }) : undefined}
            />
          </Suspense>
          <Button type="submit" aria-disabled={save.pending || !editor || undefined} className="aria-disabled:opacity-50">
            {save.pending ? "처리 중…" : id === undefined ? "만들기" : "저장"}
          </Button>
        </form>
      ) : (
        <>
          {published && can?.["page.update"] === true && <p className="my-4 text-sm">발행된 페이지는 발행 권한이 있어야 고칠 수 있습니다</p>}
          <RichHtml html={loaded?.body_html ?? ""} />
        </>
      )}
      {/* 확인 단추는 폼 밖 — 대화상자의 submit 이 React 트리를 따라 페이지 폼까지 올라가지 않게 */}
      {id !== undefined && loaded && (
        <div className="mt-6 flex flex-wrap items-start gap-2">
          {publisher && !published && <PublishButton id={id} page={loaded} dirty={dirty} refresh={refresh} done={() => (lost.current = true)} />}
          {publisher && published && <UnpublishButton id={id} refresh={refresh} done={() => (lost.current = true)} />}
          {can?.["page.delete"] === true && (!published || publisher ? <DeleteButton id={id} published={published} /> : <p className="text-sm">발행을 취소한 뒤 지울 수 있습니다</p>)}
        </div>
      )}
    </>
  );
}

/**
 * 「발행」. 미리보기와 싣는 updated_at 은 같은 응답(page = 지금 폼에 실린 응답)이다 — 문자열 그대로, Date 로 바꾸지 않는다.
 * 고치는 중이면 대화상자 대신 막힌 단추 — 화면과 다른 저장본이 나가지 않게. 고치는 중에는 대화상자가 열려 있을 수 없어 바꿔 그려도 잃는 것이 없다.
 * 409 면 다시 읽기를 기다린 뒤 끝난다 — 이 단추는 그대로 남아 409 알림과 초점이 돌아갈 Trigger 가 함께 남는다.
 */
function PublishButton({ id, page, dirty, refresh, done }: { id: string; page: PageDetail; dirty: boolean; refresh: Refresh; done: () => void }) {
  const hint = useId();
  const save = useSave({
    send: async (body: components["schemas"]["PublishInput"]) => {
      const r = await api.POST("/api/admin/pages/{id}/publish", { params: { path: { id } }, body });
      if (r.response.ok || r.response.status === 409) await refresh();
      return r;
    },
    success: "발행했습니다",
    onSuccess: done,
  });
  if (dirty) {
    return (
      <div>
        <Button type="button" aria-disabled="true" aria-describedby={hint} className="aria-disabled:opacity-50">발행</Button>
        <p id={hint} className="mt-1 text-sm">저장하지 않은 수정이 있습니다</p>
      </div>
    );
  }
  return (
    <ConfirmButton label="발행" title="발행할까요?" description={`방문자가 /${page.slug} 에서 이 내용을 봅니다`} ask save={save} values={{ updated_at: page.updated_at }}>
      <div tabIndex={0} aria-label="발행할 본문" className="max-h-64 overflow-y-auto rounded-md border p-3">
        <RichHtml html={page.body_html ?? ""} />
      </div>
    </ConfirmButton>
  );
}

function UnpublishButton({ id, refresh, done }: { id: string; refresh: Refresh; done: () => void }) {
  const save = useSave({
    send: async () => {
      const r = await api.POST("/api/admin/pages/{id}/unpublish", { params: { path: { id } } });
      if (r.response.ok) await refresh();
      return r;
    },
    success: "발행을 취소했습니다",
    onSuccess: done,
  });
  return <ConfirmButton label="발행 취소" title="발행을 취소할까요?" description="방문자가 이 주소에서 「찾을 수 없습니다」를 봅니다" ask save={save} values={null} />;
}

function DeleteButton({ id, published }: { id: string; published: boolean }) {
  const navigate = useNavigate();
  const queries = useQueryClient();
  const save = useSave({
    send: () => api.POST("/api/admin/pages/{id}/delete", { params: { path: { id } } }),
    success: "페이지를 지웠습니다",
    noticePath: () => "/admin/pages",
    onSuccess: () => {
      queries.invalidateQueries({ queryKey: ["admin", "pages"] });
      navigate("/admin/pages");
    },
  });
  return (
    <ConfirmButton
      label="삭제"
      title="페이지를 지울까요?"
      description={published ? "공개 중인 페이지입니다. 지우면 주소가 바로 「찾을 수 없습니다」가 됩니다" : undefined}
      destructive
      save={save}
      values={null}
    />
  );
}
