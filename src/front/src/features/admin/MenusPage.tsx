import { zodResolver } from "@hookform/resolvers/zod";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { useEffect, useId, useRef, useState } from "react";
import { useForm, type FieldPath } from "react-hook-form";
import { z } from "zod";
import { api } from "@/shared/api/client";
import { LoadError, LoadFailure } from "@/shared/api/load";
import type { components } from "@/shared/api/schema";
import { SaveAlert, useSave } from "@/shared/api/useSave";
import { linkHref } from "@/shared/lib/linkHref";
import { nameSchema } from "@/shared/lib/siteName";
import { useFocusOnMount } from "@/shared/lib/useFocusOnMount";
import { Button } from "@/shared/ui/button";
import { ConfirmButton } from "@/shared/ui/confirm";
import { Input } from "@/shared/ui/input";
import { Label } from "@/shared/ui/label";

type MenuItem = components["schemas"]["MenuItem"];

// 폼 칸 이름은 API 키 그대로다 — 서버 422 의 errors 키를 form.setFocus 에 바로 넘긴다
const INT32 = 2147483647;
const menuSchema = z.object({
  title: nameSchema(50),
  url: z.string().min(1, "필수입니다").refine((v) => linkHref(v) !== null, "사용할 수 없는 링크입니다"),
  parent_id: z.string(),
  // 칸은 글자(type=text)로 둔다 — type=number 는 「-」「1e」 같은 불완전한 입력의 value 가 "" 라 0 으로 저장됐다. 빈 값은 Number("") 가 0 이다. 서버가 같은 규칙으로 다시 본다
  sort_order: z.string().refine((v) => v === "" || (/^[+-]?\d+$/.test(v) && Math.abs(Number(v)) <= INT32), "정수로 입력하세요"),
});
type MenuValues = z.infer<typeof menuSchema>;

const MAX_DEPTH = 10;

/** 404 의 서버 detail(코드 상수 문구). 없으면 기본 문구 */
const notFound = (error: unknown) => {
  const detail = (error as { detail?: unknown } | undefined)?.detail;
  return typeof detail === "string" ? detail : "메뉴를 찾을 수 없습니다";
};

const childMap = (items: MenuItem[]) => {
  const kids = new Map<string | null, MenuItem[]>();
  for (const i of items) kids.set(i.parent_id ?? null, [...(kids.get(i.parent_id ?? null) ?? []), i]);
  return kids;
};

/**
 * 평면 응답을 뿌리(응답 순서)부터 자식(응답 순서)으로 깊이 10 까지 펼친다. 뿌리에 닿지 않은 행(DB 를 직접 고친 순환)은 끝에 깊이 1 로 붙인다.
 * 방문 집합을 둔다 — 순환이 뿌리에서 닿는 경로가 생겨도 멈추지 않게.
 */
function menuRows(items: MenuItem[]) {
  const kids = childMap(items);
  const rows: { item: MenuItem; depth: number }[] = [];
  const seen = new Set<string>();
  const walk = (parent: string | null, depth: number) => {
    if (depth > MAX_DEPTH) return;
    for (const item of kids.get(parent) ?? []) {
      if (seen.has(item.id ?? "")) continue;
      seen.add(item.id ?? "");
      rows.push({ item, depth });
      walk(item.id ?? null, depth + 1);
    }
  };
  walk(null, 1);
  for (const item of items) if (!seen.has(item.id ?? "")) rows.push({ item, depth: 1 });
  return rows;
}

/** id 의 자손(자기 제외). 순환이어도 끝난다. 서버가 CASCADE 로 함께 지우는 행이다. */
function descendants(items: MenuItem[], id: string) {
  const kids = childMap(items);
  const out = new Set<string>();
  const stack = [id];
  while (stack.length > 0) {
    for (const k of kids.get(stack.pop() ?? null) ?? []) {
      if (k.id === undefined || k.id === id || out.has(k.id)) continue;
      out.add(k.id);
      stack.push(k.id);
    }
  }
  return out;
}

type Node = { row: { item: MenuItem; depth: number }; kids: Node[] };

/** 깊이가 붙은 차례(앞선 행이 부모)를 중첩 목록으로 */
function nest(rows: { item: MenuItem; depth: number }[]) {
  const roots: Node[] = [];
  const last: Node[] = [];
  for (const row of rows) {
    const node: Node = { row, kids: [] };
    (row.depth === 1 ? roots : last[row.depth - 2]!.kids).push(node);
    last[row.depth - 1] = node;
  }
  return roots;
}

/** /admin/menus — 메뉴 관리(A-204). 목록 아래 폼 하나가 「추가」와 「고치기」를 오간다. 제목·링크는 글자로만 그린다. */
export function MenusPage() {
  const heading = useFocusOnMount<HTMLHeadingElement>();
  const queries = useQueryClient();
  const [editing, setEditing] = useState<MenuItem | null>(null);
  // 폼은 key 로 새로 마운트한다 — 상태를 바꿀 때마다 칸·오류·알림 띠가 비워진다. 추가는 성공할 때마다 새 key 가 필요하다
  const [fresh, setFresh] = useState(0);
  const menus = useQuery({
    queryKey: ["admin", "menus"],
    // 떠나면 지운다 — 로그아웃 뒤 같은 탭의 다른 계정에게 앞 사람의 행이 응답 전에 보이지 않게
    gcTime: 0,
    queryFn: async () => {
      const { data, response } = await api.GET("/api/admin/menus");
      if (!response.ok || !data) throw new LoadError(response.status);
      return data;
    },
  });
  const items = menus.data?.items;
  const rows = items ? menuRows(items) : [];
  // 폼이 새로 마운트되거나 줄이 사라지면 초점이 갈 곳이 없다 — h2 로 옮긴다(UserDetailPage 와 같다). 추가·저장·취소는 reset() 이 바로 옮긴다.
  // 삭제는 Radix 가 닫히며 줄 단추로 돌리는 초점을 덮으려고 다시 읽은 뒤에도 옮기되, 초점이 body(사라진 줄)일 때만이다 — 그사이 사용자가 둔 초점은 건드리지 않는다
  const lost = useRef(false);
  useEffect(() => {
    if (!lost.current) return;
    lost.current = false;
    if (document.activeElement === document.body) heading.current?.focus();
  }, [menus.dataUpdatedAt]);
  // 그사이 다른 사람이 지웠다(404). 그 줄은 다시 읽으면 사라지므로 알림은 줄 밖에 둔다
  const [missing, setMissing] = useState("");
  const reset = () => {
    setEditing(null);
    setFresh((n) => n + 1);
    heading.current?.focus();
  };
  const changed = () => {
    setMissing("");
    return Promise.all([queries.invalidateQueries({ queryKey: ["admin", "menus"] }), queries.invalidateQueries({ queryKey: ["menus"] })]);
  };
  const deleted = (id: string, below: Set<string>) => {
    lost.current = true;
    if (editing?.id !== undefined && (editing.id === id || below.has(editing.id))) reset();
  };
  return (
    <>
      <h2 ref={heading} tabIndex={-1} className="mb-4 text-xl font-semibold outline-none">메뉴</h2>
      {menus.isError && <LoadFailure error={menus.error} failed="메뉴를 불러오지 못했습니다" />}
      {missing && <p role="alert" className="my-4 rounded-md border border-destructive p-3 text-sm text-destructive">{missing}</p>}
      {items && (
        <>
          <Tree nodes={nest(rows)} label="메뉴 목록" items={items} edit={setEditing} changed={changed} deleted={deleted} missing={setMissing} />
          <MenuForm key={editing?.id ?? `new-${fresh}`} editing={editing} rows={rows} items={items} changed={changed} done={reset} cancel={reset} missing={setMissing} />
        </>
      )}
    </>
  );
}

function Tree({ nodes, label, items, edit, changed, deleted, missing }: {
  nodes: Node[];
  label?: string;
  items: MenuItem[];
  edit: (item: MenuItem) => void;
  changed: () => Promise<unknown>;
  deleted: (id: string, below: Set<string>) => void;
  missing: (detail: string) => void;
}) {
  return (
    <ul aria-label={label} className={label ? "my-4" : "ml-6"}>
      {nodes.map(({ row: { item }, kids }) => {
        const below = descendants(items, item.id ?? "");
        return (
          <li key={item.id}>
            <div className="flex flex-wrap items-center gap-2 py-1">
              <span className="min-w-0 font-medium break-words">{item.title}</span>
              <code className="text-sm break-all">{item.url}</code>
              <span className="text-sm">순서 {item.sort_order}</span>
              <Button type="button" variant="outline" size="sm" onClick={() => edit(item)}>고치기</Button>
              <DeleteButton item={item} below={below} changed={changed} deleted={deleted} missing={missing} />
            </div>
            {kids.length > 0 && <Tree nodes={kids} items={items} edit={edit} changed={changed} deleted={deleted} missing={missing} />}
          </li>
        );
      })}
    </ul>
  );
}

/** 줄마다 확인 단추와 useSave 를 따로 둔다(ConfirmButton 하나에 useSave 하나) */
function DeleteButton({ item, below, changed, deleted, missing }: { item: MenuItem; below: Set<string>; changed: () => Promise<unknown>; deleted: (id: string, below: Set<string>) => void; missing: (detail: string) => void }) {
  const queries = useQueryClient();
  const id = item.id ?? "";
  const save = useSave({
    send: async () => {
      const r = await api.POST("/api/admin/menus/{id}/delete", { params: { path: { id } } });
      // 그사이 지워졌다 — 서버 detail 을 줄 밖에 보이고(그 줄은 다시 읽으면 사라진다) 목록을 다시 읽는다
      if (r.response.status === 404) {
        missing(notFound(r.error));
        await queries.invalidateQueries({ queryKey: ["admin", "menus"] });
      }
      return r;
    },
    success: "메뉴를 지웠습니다",
    onSuccess: () => {
      void changed();
      deleted(id, below);
    },
  });
  const description = `${item.title}을 지웁니다${below.size > 0 ? `. 하위 메뉴 ${below.size}개도 함께 지워집니다` : ""}`;
  return <ConfirmButton label="삭제" title="메뉴를 지울까요?" description={description} destructive save={save} values={null} />;
}

function MenuForm({ editing, rows, items, changed, done, cancel, missing }: {
  editing: MenuItem | null;
  rows: { item: MenuItem; depth: number }[];
  items: MenuItem[];
  changed: () => Promise<unknown>;
  done: () => void;
  cancel: () => void;
  missing: (detail: string) => void;
}) {
  const queries = useQueryClient();
  const hint = useId();
  // 자기와 자손은 상위 메뉴로 고를 수 없다(편의 — 막는 것은 서버). 고를 수 없는 부모를 들고 열면 맨 위로 둔다
  const excluded = editing?.id === undefined ? new Set<string>() : new Set([editing.id, ...descendants(items, editing.id)]);
  const parent = editing?.parent_id && !excluded.has(editing.parent_id) ? editing.parent_id : "";
  const form = useForm<MenuValues>({
    resolver: zodResolver(menuSchema),
    defaultValues: { title: editing?.title ?? "", url: editing?.url ?? "", parent_id: parent, sort_order: editing ? String(editing.sort_order ?? 0) : "" },
  });
  useEffect(() => {
    if (editing) form.setFocus("title");
  }, []);
  const save = useSave<MenuValues, components["schemas"]["Created"]>({
    send: async (v) => {
      const body = { title: v.title, url: v.url, sort_order: Number(v.sort_order), ...(v.parent_id ? { parent_id: v.parent_id } : {}) };
      const r = editing?.id === undefined
        ? await api.POST("/api/admin/menus", { body })
        : await api.POST("/api/admin/menus/{id}", { params: { path: { id: editing.id } }, body });
      // 그사이 지워졌다 — 목록을 다시 읽는다. 고치던 항목이면 폼을 추가 상태로 돌린다(다시 저장해도 404 만 반복). 폼이 새로 마운트되어 폼 안 알림이 사라지므로 서버 detail 은 줄 밖에 보인다
      if (r.response.status === 404) {
        await queries.invalidateQueries({ queryKey: ["admin", "menus"] });
        if (editing) {
          missing(notFound(r.error));
          cancel();
        }
      }
      return r;
    },
    success: editing ? "메뉴를 저장했습니다" : "메뉴를 추가했습니다",
    onSuccess: () => {
      void changed();
      done();
    },
    focus: (field) => form.setFocus(field as FieldPath<MenuValues>),
  });
  const errors = form.formState.errors;
  const error = (name: FieldPath<MenuValues>) => errors[name]?.message ?? save.fieldErrors[name];
  const described = (name: FieldPath<MenuValues>, extra?: string) => {
    const ids = [extra, error(name) ? `${name}-error` : undefined].filter(Boolean).join(" ");
    return { "aria-invalid": error(name) ? (true as const) : undefined, "aria-describedby": ids || undefined };
  };
  const message = (name: FieldPath<MenuValues>) => error(name) && <p id={`${name}-error`} className="text-sm text-destructive">{error(name)}</p>;
  return (
    <form onSubmit={form.handleSubmit(save.save)} noValidate className="max-w-lg space-y-4">
      <SaveAlert failure={save.failure} />
      <div className="space-y-1">
        <Label htmlFor="title">제목</Label>
        <Input id="title" autoComplete="off" {...described("title")} {...form.register("title")} />
        {message("title")}
      </div>
      <div className="space-y-1">
        <Label htmlFor="url">링크</Label>
        <Input id="url" autoComplete="off" {...described("url", hint)} {...form.register("url")} />
        <p id={hint} className="text-sm">/about 처럼 / 로 시작하는 주소나 https:// 주소</p>
        {message("url")}
      </div>
      <div className="space-y-1">
        <Label htmlFor="parent_id">상위 메뉴</Label>
        <select id="parent_id" className="h-8 w-full rounded-lg border border-input bg-transparent px-2.5 text-base md:text-sm" {...described("parent_id")} {...form.register("parent_id")}>
          <option value="">없음(맨 위)</option>
          {rows.filter(({ item }) => !excluded.has(item.id ?? "")).map(({ item, depth }) => (
            <option key={item.id} value={item.id}>{"— ".repeat(depth - 1)}{item.title}</option>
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
        {editing && <Button type="button" variant="outline" onClick={cancel}>취소</Button>}
      </div>
    </form>
  );
}
