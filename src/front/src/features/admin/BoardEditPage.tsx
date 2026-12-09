import { zodResolver } from "@hookform/resolvers/zod";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { useEffect } from "react";
import { useForm, type FieldPath, type Resolver } from "react-hook-form";
import { Link, useNavigate, useParams } from "react-router";
import { z } from "zod";
import { useMe } from "@/features/auth/useMe";
import { PAGE_TEMPLATE_KEYS, PAGE_TEMPLATES, templateOf } from "@/features/page/pageTemplates";
import { api } from "@/shared/api/client";
import { LoadError, LoadFailure } from "@/shared/api/load";
import type { components } from "@/shared/api/schema";
import { SaveAlert, useSave } from "@/shared/api/useSave";
import { nameSchema } from "@/shared/lib/siteName";
import { useFocusOnMount } from "@/shared/lib/useFocusOnMount";
import { Button } from "@/shared/ui/button";
import { ConfirmButton } from "@/shared/ui/confirm";
import { Input } from "@/shared/ui/input";
import { Label } from "@/shared/ui/label";

/** 프리셋 셋(서버 board/Preset 의 키). 무엇을 넣는지는 서버가 정한다 — 여기는 고르는 이름과 한 줄 설명뿐이다. */
const PRESETS = [
  { key: "public", label: "공개", hint: "누구나 읽고, 회원이 글·댓글을 씁니다" },
  { key: "members", label: "회원전용", hint: "회원만 읽고 씁니다" },
  { key: "private", label: "비공개", hint: "편집자·운영자만 읽고 씁니다" },
] as const;

// 목록 모양(해석 20). 값은 서버 BoardsController.LIST_STYLES·DB CHECK 와 같다(짝 시험이 서버 소스와 대조한다)
const LIST_STYLES = ["list", "gallery"] as const;
const LIST_STYLE_LABELS: Record<(typeof LIST_STYLES)[number], string> = { list: "목록", gallery: "갤러리" };
const listStyleOf = (v: string | undefined) => LIST_STYLES.find((k) => k === v) ?? "list";

// 서버 BoardsController 의 칸 검사와 같은 규칙·문구. 쪽당 글 수는 글자로 쥔다 — 빈 칸·소수를 숫자 변환이 바꿔 받지 않게(MenusPage 의 순서 칸과 같다)
const fields = {
  name: nameSchema(100),
  slug: z.string().min(1, "필수입니다").max(64, "64자 이하").regex(/^[a-z0-9][a-z0-9-]*$/, "소문자·숫자·하이픈만 쓸 수 있습니다"),
  skin: z.enum(PAGE_TEMPLATE_KEYS),
  per_page: z.string().min(1, "필수입니다").regex(/^\d+$/, "정수로 입력하세요").refine((v) => Number(v) >= 1 && Number(v) <= 100, "1 이상 100 이하"),
  allow_secret: z.boolean(),
  allow_comments: z.boolean(),
  list_style: z.enum(LIST_STYLES),
  allow_attachments: z.boolean(),
};
// 프리셋은 기본값이 없다 — 설치자 대신 공개 범위를 고르지 않는다. 편집에는 프리셋이 없다(만들 때의 출발점일 뿐이다)
const preset = z.enum(["public", "members", "private"], { error: "필수입니다" });
const newSchema = z.object({ ...fields, preset });
const editSchema = z.object({ ...fields, preset: preset.optional() });
type Values = z.infer<typeof editSchema>;

/** /admin/boards/new 와 /admin/boards/:id(A-305). 두 라우트가 같은 부품이라 id 마다 새로 마운트한다 — 만든 뒤 옮겨도 만들 때의 폼이 남지 않게. */
export function BoardEditPage() {
  const { id } = useParams();
  return <BoardEdit key={id ?? "new"} id={id} />;
}

/** 저장·삭제는 board.manage 가 있을 때만이다 — board.view 만 있으면(editor) 읽기만 한다. 삭제는 서버가 재인증을 묻는다. */
function BoardEdit({ id }: { id?: string }) {
  const heading = useFocusOnMount<HTMLHeadingElement>();
  const navigate = useNavigate();
  const queries = useQueryClient();
  const can = useMe().data?.can;
  const detail = useQuery({
    queryKey: ["admin", "board", id],
    enabled: id !== undefined,
    // 떠나면 지운다 — 로그아웃 뒤 같은 탭의 다른 계정에게 앞 사람의 값이 응답 전에 보이지 않게
    gcTime: 0,
    // 다시 읽으면 폼을 다시 채운다 — 창 초점으로 다시 읽어 고치던 값을 덮지 않게
    refetchOnWindowFocus: false,
    refetchOnReconnect: false,
    queryFn: async () => {
      const { data, response } = await api.GET("/api/admin/boards/{id}", { params: { path: { id: id ?? "" } } });
      if (!response.ok || !data) throw new LoadError(response.status);
      return data;
    },
  });
  const form = useForm<Values>({
    // 두 스키마는 preset 이 필수냐만 다르다 — 폼 형은 선택(편집) 쪽이다
    resolver: zodResolver(id === undefined ? newSchema : editSchema) as Resolver<Values>,
    defaultValues: { name: "", slug: "", skin: "default", per_page: "20", allow_secret: false, allow_comments: true, list_style: "list", allow_attachments: false },
  });
  const data = detail.data;
  useEffect(() => {
    if (data) form.reset({ name: data.name ?? "", slug: data.slug ?? "", skin: templateOf(data.skin), per_page: String(data.per_page ?? ""), allow_secret: data.allow_secret ?? false, allow_comments: data.allow_comments ?? true, list_style: listStyleOf(data.list_style), allow_attachments: data.allow_attachments ?? false });
  }, [data]);

  const input = (v: Values): components["schemas"]["BoardInput"] => ({ name: v.name, slug: v.slug, skin: v.skin, per_page: Number(v.per_page), allow_secret: v.allow_secret, allow_comments: v.allow_comments, list_style: v.list_style, allow_attachments: v.allow_attachments });
  const save = useSave<Values, components["schemas"]["BoardCreated"]>({
    send: async (v) => {
      if (id === undefined) return api.POST("/api/admin/boards", { body: { ...input(v), preset: v.preset } });
      const r = await api.POST("/api/admin/boards/{id}", { params: { path: { id } }, body: input(v) });
      if (r.response.ok) await Promise.all([queries.invalidateQueries({ queryKey: ["admin", "board", id] }), queries.invalidateQueries({ queryKey: ["admin", "boards"] })]);
      return r;
    },
    success: id === undefined ? "게시판을 만들었습니다" : "게시판을 저장했습니다",
    noticePath: id === undefined ? (d) => `/admin/boards/${d?.id}` : undefined,
    onSuccess: (d) => {
      if (id !== undefined) return;
      queries.invalidateQueries({ queryKey: ["admin", "boards"] });
      navigate(`/admin/boards/${d?.id}`);
    },
    focus: (field) => form.setFocus(field as FieldPath<Values>),
  });
  // 확인 단추 하나에 useSave 하나(ConfirmButton)
  const remove = useSave({
    send: () => api.POST("/api/admin/boards/{id}/delete", { params: { path: { id: id ?? "" } } }),
    success: "게시판을 지웠습니다",
    noticePath: () => "/admin/boards",
    onSuccess: () => {
      queries.invalidateQueries({ queryKey: ["admin", "boards"] });
      navigate("/admin/boards");
    },
  });

  const head = <h2 ref={heading} tabIndex={-1} className="mb-4 text-xl font-semibold outline-none">{id === undefined ? "새 게시판" : "게시판 편집"}</h2>;
  if (id !== undefined && !data) {
    return (
      <>
        {head}
        {detail.isError && <LoadFailure error={detail.error} failed="게시판을 불러오지 못했습니다" />}
      </>
    );
  }
  if (data && can?.["board.manage"] !== true) {
    return (
      <>
        {head}
        <dl className="grid grid-cols-[auto_1fr] gap-x-4 gap-y-1 text-sm">
          <dt>이름</dt>
          <dd>{data.name}</dd>
          <dt>주소</dt>
          <dd>/board/{data.slug}</dd>
          <dt>모양</dt>
          <dd>{PAGE_TEMPLATES[templateOf(data.skin)].label}</dd>
          <dt>목록 모양</dt>
          <dd>{LIST_STYLE_LABELS[listStyleOf(data.list_style)]}</dd>
          <dt>쪽당 글 수</dt>
          <dd>{data.per_page}</dd>
          <dt>비밀글 허용</dt>
          <dd>{data.allow_secret ? "예" : "아니요"}</dd>
          <dt>댓글 받기</dt>
          <dd>{data.allow_comments ? "예" : "아니요"}</dd>
          <dt>파일 첨부 허용</dt>
          <dd>{data.allow_attachments ? "예" : "아니요"}</dd>
          <dt>글</dt>
          <dd>{data.post_count ?? 0}개</dd>
        </dl>
      </>
    );
  }

  const errors = form.formState.errors;
  const error = (name: FieldPath<Values>) => errors[name]?.message ?? save.fieldErrors[name];
  const described = (name: FieldPath<Values>) =>
    error(name) ? { "aria-invalid": true as const, "aria-describedby": `${name}-error` } : {};
  const message = (name: FieldPath<Values>) => error(name) && <p id={`${name}-error`} className="text-sm text-destructive">{error(name)}</p>;
  return (
    <>
      {head}
      {id !== undefined && <p className="mb-4"><Link to={`/admin/boards/${id}/fields`} className="underline">필드 관리</Link></p>}
      <form onSubmit={form.handleSubmit(save.save)} noValidate className="max-w-2xl space-y-4">
        <SaveAlert failure={save.failure} />
        <div className="space-y-1">
          <Label htmlFor="name">이름</Label>
          <Input id="name" autoComplete="off" {...described("name")} {...form.register("name")} />
          {message("name")}
        </div>
        <div className="space-y-1">
          <Label htmlFor="slug">주소</Label>
          <div className="flex items-center gap-1">
            <span className="text-sm">/board/</span>
            <Input id="slug" autoComplete="off" {...described("slug")} {...form.register("slug")} />
          </div>
          {message("slug")}
        </div>
        <div className="space-y-1">
          <Label htmlFor="skin">모양</Label>
          <select id="skin" className="h-8 w-full rounded-lg border border-input bg-transparent px-2.5 text-base md:text-sm" {...described("skin")} {...form.register("skin")}>
            {PAGE_TEMPLATE_KEYS.map((key) => <option key={key} value={key}>{PAGE_TEMPLATES[key].label}</option>)}
          </select>
          {message("skin")}
        </div>
        <div className="space-y-1">
          <Label htmlFor="list_style">목록 모양</Label>
          <select id="list_style" className="h-8 w-full rounded-lg border border-input bg-transparent px-2.5 text-base md:text-sm" {...described("list_style")} {...form.register("list_style")}>
            {LIST_STYLES.map((key) => <option key={key} value={key}>{LIST_STYLE_LABELS[key]}</option>)}
          </select>
          {message("list_style")}
        </div>
        <div className="space-y-1">
          <Label htmlFor="per_page">쪽당 글 수</Label>
          <Input id="per_page" type="number" inputMode="numeric" min={1} max={100} {...described("per_page")} {...form.register("per_page")} />
          {message("per_page")}
        </div>
        <div className="flex items-center gap-2">
          <input id="allow_secret" type="checkbox" {...form.register("allow_secret")} />
          <Label htmlFor="allow_secret">비밀글 허용</Label>
        </div>
        {/* 끄면 작성만 막는다 — 있는 댓글은 그대로 보인다(S-14) */}
        <div className="flex items-center gap-2">
          <input id="allow_comments" type="checkbox" {...form.register("allow_comments")} />
          <Label htmlFor="allow_comments">댓글 받기</Label>
        </div>
        {/* 끄면 올리기만 막는다 — 있는 첨부는 그대로 받고 작성자가 지울 수 있다 */}
        <div className="flex items-center gap-2">
          <input id="allow_attachments" type="checkbox" {...form.register("allow_attachments")} />
          <Label htmlFor="allow_attachments">파일 첨부 허용</Label>
        </div>
        {id === undefined && (
          <fieldset className="space-y-2" {...(error("preset") ? { "aria-describedby": "preset-error" } : {})}>
            <legend className="text-sm font-medium">권한 프리셋</legend>
            {PRESETS.map((p) => (
              <div key={p.key} className="flex items-start gap-2">
                <input type="radio" id={`preset-${p.key}`} value={p.key} aria-describedby={`preset-${p.key}-hint`} aria-invalid={error("preset") ? true : undefined} {...form.register("preset")} />
                <div>
                  <Label htmlFor={`preset-${p.key}`}>{p.label}</Label>
                  <p id={`preset-${p.key}-hint`} className="text-sm">{p.hint}</p>
                </div>
              </div>
            ))}
            {message("preset")}
          </fieldset>
        )}
        <Button type="submit" aria-disabled={save.pending || undefined} className="aria-disabled:opacity-50">
          {save.pending ? "처리 중…" : id === undefined ? "만들기" : "저장"}
        </Button>
      </form>
      {/* 확인 단추는 폼 밖 — 대화상자의 submit 이 React 트리를 따라 폼까지 올라가지 않게 */}
      {id !== undefined && data && (
        <div className="mt-6">
          <ConfirmButton
            label="삭제"
            title="게시판을 지울까요?"
            description={`/board/${data.slug} 게시판을 지웁니다. 글 ${data.post_count ?? 0}개와 범위 부여 ${data.grant_count ?? 0}행이 함께 지워집니다. 이 주소를 가리키는 메뉴 항목은 남지만 공개 메뉴에서는 빠집니다`}
            destructive
            save={remove}
            values={null}
          />
        </div>
      )}
    </>
  );
}
