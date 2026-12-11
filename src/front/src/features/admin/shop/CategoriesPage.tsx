import { zodResolver } from "@hookform/resolvers/zod";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { useEffect, useRef, useState } from "react";
import { useForm, type FieldPath } from "react-hook-form";
import { z } from "zod";
import { useMe } from "@/features/auth/useMe";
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

type Category = components["schemas"]["CategoryItem"];

const KEY = ["admin", "shop", "categories"];
const INT32 = 2147483647;

// 칸 이름은 API 키 그대로다 — 서버 422 의 errors 키가 그 칸 옆에 보인다. 주소는 서버가 페이지 주소 규칙으로 본다(만들 때만 보낸다)
const categorySchema = z.object({
  name: nameSchema(100),
  slug: z.string(),
  parent_id: z.string(),
  // 메뉴와 같다 — 칸은 글자로 두고 빈 값은 0
  sort_order: z.string().refine((v) => v === "" || (/^[+-]?\d+$/.test(v) && Math.abs(Number(v)) <= INT32), "정수로 입력하세요"),
});
type CategoryValues = z.infer<typeof categorySchema>;

export type Node = { item: Category; depth: number; kids: Node[] };

/** product.manage 만 있고 product.view 가 없는 역할의 안내(3-A2 스펙 5.3, R-11). 새 상품 화면도 같은 글자다 */
export const VIEW_HINT = "상품 목록과 편집 화면을 열려면 「상품 보기」(product.view) 권한도 있어야 합니다";

/**
 * 평면 응답(서버 정렬 순)을 뿌리부터 자식으로 편다. 방문 집합을 둬 DB 를 직접 고친 고리에서도 멈춘다 — 뿌리에서 닿지 않은 행은 끝에 뿌리로 붙인다.
 * flat 은 같은 차례에 깊이가 붙은 줄이다(상위 선택지).
 */
export function tree(items: Category[]) {
  const kids = new Map<string | null, Category[]>();
  for (const i of items) kids.set(i.parent_id ?? null, [...(kids.get(i.parent_id ?? null) ?? []), i]);
  const seen = new Set<string | undefined>();
  const flat: Node[] = [];
  const grow = (item: Category, depth: number): Node => {
    seen.add(item.id);
    const node: Node = { item, depth, kids: [] };
    flat.push(node);
    for (const k of kids.get(item.id ?? null) ?? []) if (!seen.has(k.id)) node.kids.push(grow(k, depth + 1));
    return node;
  };
  const roots = (kids.get(null) ?? []).map((i) => grow(i, 1));
  for (const i of items) if (!seen.has(i.id)) roots.push(grow(i, 1));
  return { roots, flat };
}

/** /admin/shop/categories — 카테고리 관리(A-509). 목록 아래 폼 하나가 「추가」와 「고치기」를 오간다. 이름·주소는 글자로만 그린다. */
export function CategoriesPage() {
  const heading = useFocusOnMount<HTMLHeadingElement>();
  const queries = useQueryClient();
  const can = useMe().data?.can;
  const [editing, setEditing] = useState<Category | null>(null);
  // 폼은 key 로 새로 마운트한다 — 추가가 성공할 때마다 칸·오류가 비워진다
  const [fresh, setFresh] = useState(0);
  const categories = useQuery({
    queryKey: KEY,
    // 떠나면 지운다 — 로그아웃 뒤 같은 탭의 다른 계정에게 앞 사람의 행이 응답 전에 보이지 않게
    gcTime: 0,
    queryFn: async () => {
      const { data, response } = await api.GET("/api/admin/shop/categories");
      if (!response.ok || !data) throw new LoadError(response.status);
      return data;
    },
  });
  const items = categories.data?.items;
  const { roots, flat } = tree(items ?? []);
  // 지운 줄이 사라지면 초점이 body 로 간다 — 다시 읽은 뒤 그때만 h2 로 옮긴다(MenusPage 와 같다)
  const lost = useRef(false);
  useEffect(() => {
    if (!lost.current) return;
    lost.current = false;
    if (document.activeElement === document.body) heading.current?.focus();
  }, [categories.dataUpdatedAt]);
  const reset = () => {
    setEditing(null);
    setFresh((n) => n + 1);
    heading.current?.focus();
  };
  const changed = () => void queries.invalidateQueries({ queryKey: KEY });
  const deleted = (id: string | undefined) => {
    lost.current = true;
    changed();
    if (editing?.id === id) reset();
  };
  return (
    <>
      <h2 ref={heading} tabIndex={-1} className="mb-4 text-xl font-semibold outline-none">카테고리</h2>
      {can?.["product.view"] !== true && <p className="mb-4 text-sm">{VIEW_HINT}</p>}
      {categories.isError && <LoadFailure error={categories.error} failed="카테고리를 불러오지 못했습니다" />}
      {items && (
        <>
          <Branch nodes={roots} label="카테고리 목록" edit={setEditing} deleted={deleted} />
          <CategoryForm key={editing?.id ?? `new-${fresh}`} editing={editing} flat={flat} changed={changed} done={reset} />
        </>
      )}
    </>
  );
}

function Branch({ nodes, label, edit, deleted }: { nodes: Node[]; label?: string; edit: (item: Category) => void; deleted: (id: string | undefined) => void }) {
  return (
    <ul aria-label={label} className={label ? "my-4" : "ml-6"}>
      {nodes.map(({ item, kids }) => (
        <li key={item.id}>
          <div className="flex flex-wrap items-center gap-2 py-1">
            <span className="min-w-0 font-medium break-words">{item.name}</span>
            <code className="text-sm break-all">{item.slug}</code>
            <span className="text-sm">순서 {item.sort_order}</span>
            <Button type="button" variant="outline" size="sm" onClick={() => edit(item)}>고치기</Button>
            <DeleteButton item={item} deleted={deleted} />
          </div>
          {kids.length > 0 && <Branch nodes={kids} edit={edit} deleted={deleted} />}
        </li>
      ))}
    </ul>
  );
}

/** 줄마다 확인 단추와 useSave 를 따로 둔다. 하위가 있으면 서버가 409 로 거절한다 — 그 문구가 알림이다 */
function DeleteButton({ item, deleted }: { item: Category; deleted: (id: string | undefined) => void }) {
  const save = useSave({
    send: () => api.POST("/api/admin/shop/categories/{id}/delete", { params: { path: { id: item.id ?? "" } } }),
    success: "카테고리를 지웠습니다",
    onSuccess: () => deleted(item.id),
  });
  return <ConfirmButton label="삭제" title="카테고리를 지울까요?" description={`${item.name}을 지웁니다`} destructive save={save} values={null} />;
}

function CategoryForm({ editing, flat, changed, done }: { editing: Category | null; flat: Node[]; changed: () => void; done: () => void }) {
  const form = useForm<CategoryValues>({
    resolver: zodResolver(categorySchema),
    defaultValues: { name: editing?.name ?? "", slug: "", parent_id: editing?.parent_id ?? "", sort_order: editing ? String(editing.sort_order ?? 0) : "" },
  });
  useEffect(() => {
    if (editing) form.setFocus("name");
  }, []);
  const save = useSave<CategoryValues, components["schemas"]["Created"]>({
    send: async (v) => {
      const body = { name: v.name, sort_order: Number(v.sort_order), ...(v.parent_id ? { parent_id: v.parent_id } : {}) };
      // 고치기 본문에는 주소가 없다 — 공개 URL 이라 만든 뒤 바꾸지 않는다(A1-11)
      return editing?.id === undefined
        ? await api.POST("/api/admin/shop/categories", { body: { ...body, slug: v.slug } })
        : await api.POST("/api/admin/shop/categories/{id}", { params: { path: { id: editing.id } }, body });
    },
    success: editing ? "카테고리를 저장했습니다" : "카테고리를 추가했습니다",
    onSuccess: () => {
      changed();
      done();
    },
    focus: (field) => form.setFocus(field as FieldPath<CategoryValues>),
  });
  const errors = form.formState.errors;
  const error = (name: FieldPath<CategoryValues>) => errors[name]?.message ?? save.fieldErrors[name];
  const described = (name: FieldPath<CategoryValues>) =>
    error(name) ? { "aria-invalid": true as const, "aria-describedby": `${name}-error` } : {};
  const message = (name: FieldPath<CategoryValues>) => error(name) && <p id={`${name}-error`} className="text-sm text-destructive">{error(name)}</p>;
  return (
    <form onSubmit={form.handleSubmit(save.save)} noValidate className="max-w-lg space-y-4">
      <SaveAlert failure={save.failure} />
      <div className="space-y-1">
        <Label htmlFor="name">이름</Label>
        <Input id="name" autoComplete="off" {...described("name")} {...form.register("name")} />
        {message("name")}
      </div>
      {editing ? (
        <p className="text-sm">주소(바꿀 수 없음) <code className="break-all">{editing.slug}</code></p>
      ) : (
        <div className="space-y-1">
          <Label htmlFor="slug">주소</Label>
          <Input id="slug" autoComplete="off" {...described("slug")} {...form.register("slug")} />
          {message("slug")}
        </div>
      )}
      <div className="space-y-1">
        <Label htmlFor="parent_id">상위 카테고리</Label>
        <select id="parent_id" className="h-8 w-full rounded-lg border border-input bg-transparent px-2.5 text-base md:text-sm" {...described("parent_id")} {...form.register("parent_id")}>
          <option value="">최상위</option>
          {flat.map(({ item, depth }) => (
            <option key={item.id} value={item.id}>{"— ".repeat(depth - 1)}{item.name}</option>
          ))}
        </select>
        {message("parent_id")}
      </div>
      <div className="space-y-1">
        <Label htmlFor="sort_order">순서</Label>
        <Input id="sort_order" {...described("sort_order")} {...form.register("sort_order")} />
        {message("sort_order")}
      </div>
      <div className="flex gap-2">
        <Button type="submit" aria-disabled={save.pending || undefined} className="aria-disabled:opacity-50">
          {save.pending ? "처리 중…" : editing ? "저장" : "추가"}
        </Button>
        {editing && <Button type="button" variant="outline" onClick={done}>취소</Button>}
      </div>
    </form>
  );
}
