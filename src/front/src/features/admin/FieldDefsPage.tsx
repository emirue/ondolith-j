import { zodResolver } from "@hookform/resolvers/zod";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { useEffect, useState } from "react";
import { useForm, type FieldPath } from "react-hook-form";
import { Link } from "react-router";
import { z } from "zod";
import { api } from "@/shared/api/client";
import { LoadError, LoadFailure } from "@/shared/api/load";
import type { components } from "@/shared/api/schema";
import { SaveAlert, useSave } from "@/shared/api/useSave";
import { nameSchema, stripSiteName } from "@/shared/lib/siteName";
import { useFocusOnMount } from "@/shared/lib/useFocusOnMount";
import {
  AlertDialog,
  AlertDialogAction,
  AlertDialogCancel,
  AlertDialogContent,
  AlertDialogDescription,
  AlertDialogFooter,
  AlertDialogHeader,
  AlertDialogTitle,
} from "@/shared/ui/alert-dialog";
import { Button } from "@/shared/ui/button";
import { ConfirmButton } from "@/shared/ui/confirm";
import { Input } from "@/shared/ui/input";
import { Label } from "@/shared/ui/label";

// 회원 항목(UserFieldItem·UserFieldInput)은 게시판 필드에서 show_in_list 만 없는 모양이다
type FieldItem = components["schemas"]["FieldItem"];
type Body = components["schemas"]["FieldInput"];
type Reply<T = unknown> = Promise<{ response: Response; data?: T; error?: unknown }>;

/** 서버 CustomFields.TYPES 순서. 이름표는 화면 글자다. */
const TYPES = [
  ["text", "한 줄 글"], ["textarea", "여러 줄 글"], ["number", "숫자"], ["select", "하나 고르기"],
  ["checkbox", "체크"], ["multiselect", "여러 개 고르기"], ["date", "날짜"], ["url", "주소"],
] as const;
const typeLabel = (type: string | undefined) => TYPES.find(([t]) => t === type)?.[1] ?? type;
const choice = (type: string) => type === "select" || type === "multiselect";

// 서버 CustomFields.defErrors 와 같은 규칙·문구(편의 — 판정은 서버). 선택지 수·글자·중복·총량은 서버만 본다. 순서는 MenusPage 와 같은 정수 글자.
// 예약 키만 갈래마다 다르다(서버 BoardFieldsController.RESERVED·UserFieldsController.RESERVED)
const INT32 = 2147483647;
const schemaFor = (reserved: string[]) => z.object({
  key: z.string().min(1, "필수입니다").regex(/^[a-z][a-z0-9_]{0,31}$/, "소문자로 시작하는 소문자·숫자·밑줄 32자 이하").refine((v) => !reserved.includes(v), "쓸 수 없는 키입니다"),
  label: nameSchema(100),
  type: z.string(),
  required: z.boolean(),
  show_in_list: z.boolean(),
  options: z.string(),
  sort_order: z.string().refine((v) => v === "" || (/^[+-]?\d+$/.test(v) && Math.abs(Number(v)) <= INT32), "정수로 입력하세요"),
});
type Values = z.infer<ReturnType<typeof schemaFor>>;
const BOARD_SCHEMA = schemaFor(["id", "title", "body", "author_id", "board_id"]);
const USER_SCHEMA = schemaFor(["id", "email", "password", "display_name", "is_active", "is_admin", "email_verified_at", "custom_fields"]);

/** 갈래마다 다른 것은 이 표 하나다 — API 넷, 쿼리 키, 예약 키, 「목록에 보임」 칸, 문구(2-G 해석 15). 경로는 글자 그대로 둔다(생성 형 검사). */
type Kind = {
  queryKey: string[];
  list: () => Reply<{ items?: FieldItem[] }>;
  create: (body: Body) => Reply;
  update: (fieldId: string, body: Body) => Reply;
  remove: (fieldId: string) => Reply;
  back?: string;
  schema: ReturnType<typeof schemaFor>;
  showInList: boolean;
  text: { heading: string; failed: string; list: string; create: string; edit: string; saved: string; deleted: string; deleteTitle: string; deleteDescription: string; changeTitle: string; change: string };
};

function kindOf(kind: "board" | "user", boardId: string): Kind {
  if (kind === "user") {
    return {
      queryKey: ["admin", "user-fields"],
      list: () => api.GET("/api/admin/user-fields"),
      create: (body) => api.POST("/api/admin/user-fields", { body }),
      update: (fieldId, body) => api.POST("/api/admin/user-fields/{id}", { params: { path: { id: fieldId } }, body }),
      remove: (fieldId) => api.POST("/api/admin/user-fields/{id}/delete", { params: { path: { id: fieldId } } }),
      schema: USER_SCHEMA,
      showInList: false,
      text: {
        heading: "회원 항목", failed: "회원 항목을 불러오지 못했습니다", list: "회원 항목 목록", create: "새 회원 항목", edit: "회원 항목 고치기",
        saved: "회원 항목을 저장했습니다", deleted: "회원 항목을 지웠습니다", deleteTitle: "회원 항목을 지울까요?", deleteDescription: "회원이 넣은 값은 남고 화면에만 보이지 않습니다",
        changeTitle: "회원 항목을 바꿀까요?",
        change: "키나 타입을 바꾸면 회원이 넣은 값이 화면에 보이지 않거나 새 타입과 맞지 않을 수 있습니다. 값은 지우지 않습니다. 맞지 않는 값은 내 정보 화면에서 빈 칸으로 보이고, 필수 항목이면 다시 입력해야 저장됩니다",
      },
    };
  }
  return {
    queryKey: ["admin", "board", boardId, "fields"],
    list: () => api.GET("/api/admin/boards/{id}/fields", { params: { path: { id: boardId } } }),
    create: (body) => api.POST("/api/admin/boards/{id}/fields", { params: { path: { id: boardId } }, body }),
    update: (fieldId, body) => api.POST("/api/admin/boards/{id}/fields/{fieldId}", { params: { path: { id: boardId, fieldId } }, body }),
    remove: (fieldId) => api.POST("/api/admin/boards/{id}/fields/{fieldId}/delete", { params: { path: { id: boardId, fieldId } } }),
    back: `/admin/boards/${boardId}`,
    schema: BOARD_SCHEMA,
    showInList: true,
    text: {
      heading: "게시판 필드", failed: "필드를 불러오지 못했습니다", list: "필드 목록", create: "새 필드", edit: "필드 고치기",
      saved: "필드를 저장했습니다", deleted: "필드를 지웠습니다", deleteTitle: "필드를 지울까요?", deleteDescription: "이미 쓴 글의 값은 남고 화면에만 보이지 않습니다",
      changeTitle: "필드를 바꿀까요?",
      change: "키나 타입을 바꾸면 이미 쓴 글의 값이 화면에 보이지 않거나 새 타입과 맞지 않을 수 있습니다. 값은 지우지 않습니다. 맞지 않는 값은 글 수정 화면에서 빈 칸으로 보이고, 필수 항목이면 다시 입력해야 저장됩니다",
    },
  };
}

/**
 * 필드 정의 화면 — 게시판 필드(A-306, 스펙 4.5)와 회원 항목(A-406, 스펙 8.5)이 함께 쓴다. 목록·추가·고치기·지우기.
 * 판정(board.manage·user.update·정의 검사)은 서버다. POST 셋은 재인증 대상이 아니다(스펙 1.9).
 * 키·타입을 바꾸거나 지워도 값은 남는다 — 화면은 묻고 보낸다(2-C 해석 17).
 */
export function FieldDefsPage({ kind, boardId = "" }: { kind: "board" | "user"; boardId?: string }) {
  const k = kindOf(kind, boardId);
  const heading = useFocusOnMount<HTMLHeadingElement>();
  const queries = useQueryClient();
  const [editing, setEditing] = useState<FieldItem | null>(null);
  // 폼은 key 로 새로 마운트한다 — 저장·취소마다 칸·오류·알림이 비워진다(MenusPage 와 같다)
  const [fresh, setFresh] = useState(0);
  const queryKey = k.queryKey;
  const fields = useQuery({
    queryKey,
    // 떠나면 지운다 — 로그아웃 뒤 같은 탭의 다른 계정에게 앞 사람의 행이 응답 전에 보이지 않게
    gcTime: 0,
    queryFn: async () => {
      const { data, response } = await k.list();
      if (!response.ok || !data) throw new LoadError(response.status);
      return data;
    },
  });
  const changed = () => queries.invalidateQueries({ queryKey });
  const reset = () => {
    setEditing(null);
    setFresh((n) => n + 1);
    heading.current?.focus();
  };
  const items = fields.data?.items;
  return (
    <>
      <h2 ref={heading} tabIndex={-1} className="mb-2 text-xl font-semibold outline-none">{k.text.heading}</h2>
      {k.back && <p className="mb-4"><Link to={k.back} className="underline">게시판 설정</Link></p>}
      {fields.isError && <LoadFailure error={fields.error} failed={k.text.failed} />}
      {items && (
        <>
          <ul aria-label={k.text.list} className="my-4">
            {items.map((f) => (
              <li key={f.id}>
                <div className="flex flex-wrap items-center gap-2 py-1">
                  <span className="min-w-0 font-medium [overflow-wrap:anywhere]">{f.label}</span>
                  <code className="min-w-0 text-sm [overflow-wrap:anywhere]">{f.key}</code>
                  <span className="text-sm">{typeLabel(f.type)}</span>
                  {f.required && <span className="text-sm">필수</span>}
                  {f.show_in_list && <span className="text-sm">목록에 보임</span>}
                  <span className="text-sm">순서 {f.sort_order}</span>
                  <Button type="button" variant="outline" size="sm" onClick={() => setEditing(f)}>고치기</Button>
                  <DeleteField k={k} item={f} deleted={() => {
                    void changed();
                    if (editing?.id === f.id) reset();
                  }} />
                </div>
              </li>
            ))}
          </ul>
          <FieldForm key={editing?.id ?? `new-${fresh}`} k={k} editing={editing} done={() => {
            void changed();
            reset();
          }} cancel={reset} />
        </>
      )}
    </>
  );
}

/** 줄마다 확인 단추와 useSave 를 따로 둔다(ConfirmButton 하나에 useSave 하나). */
function DeleteField({ k, item, deleted }: { k: Kind; item: FieldItem; deleted: () => void }) {
  const save = useSave({
    send: () => k.remove(item.id ?? ""),
    success: k.text.deleted,
    onSuccess: deleted,
  });
  return <ConfirmButton label="지우기" title={k.text.deleteTitle} description={k.text.deleteDescription} destructive save={save} values={null} />;
}

function FieldForm({ k, editing, done, cancel }: { k: Kind; editing: FieldItem | null; done: () => void; cancel: () => void }) {
  const form = useForm<Values>({
    resolver: zodResolver(k.schema),
    defaultValues: editing
      ? { key: editing.key ?? "", label: editing.label ?? "", type: editing.type ?? "text", required: editing.required === true, show_in_list: editing.show_in_list === true, options: (editing.options ?? []).join("\n"), sort_order: String(editing.sort_order ?? 0) }
      : { key: "", label: "", type: "text", required: false, show_in_list: false, options: "", sort_order: "" },
  });
  useEffect(() => {
    if (editing) form.setFocus("key");
  }, []);
  // 키·타입을 바꾼 저장은 검사를 지난 뒤 묻는다(해석 17). 단추와 Enter 가 같은 길이다
  const [asking, setAsking] = useState<Values | null>(null);
  const save = useSave<Values>({
    send: (v) => {
      // 회원 항목은 show_in_list 칸 자체를 보내지 않는다(S-20)
      const body = {
        key: v.key, label: v.label, type: v.type, required: v.required, ...(k.showInList ? { show_in_list: v.show_in_list } : {}),
        options: choice(v.type) ? v.options.split("\n").map(stripSiteName).filter((o) => o !== "") : [],
        sort_order: v.sort_order === "" ? 0 : Number(v.sort_order),
      };
      return editing?.id === undefined ? k.create(body) : k.update(editing.id, body);
    },
    success: k.text.saved,
    onSuccess: done,
    focus: (field) => form.setFocus(field as FieldPath<Values>),
  });
  const submit = (v: Values) => (editing && (v.key !== editing.key || v.type !== editing.type) ? setAsking(v) : save.save(v));

  const errors = form.formState.errors;
  const error = (name: FieldPath<Values>) => errors[name]?.message ?? save.fieldErrors[name];
  const described = (name: FieldPath<Values>) =>
    error(name) ? { "aria-invalid": true as const, "aria-describedby": `${name}-error` } : {};
  const message = (name: FieldPath<Values>) => error(name) && <p id={`${name}-error`} className="text-sm text-destructive [overflow-wrap:anywhere]">{error(name)}</p>;
  const box = "w-full rounded-lg border border-input bg-transparent px-2.5 text-base md:text-sm";
  return (
    <>
      <h3 className="mb-2 text-lg font-semibold">{editing ? k.text.edit : k.text.create}</h3>
      <form onSubmit={form.handleSubmit(submit)} noValidate className="max-w-lg space-y-4">
        <SaveAlert failure={save.failure} />
        <div className="space-y-1">
          <Label htmlFor="key">키</Label>
          <Input id="key" autoComplete="off" {...described("key")} {...form.register("key")} />
          {message("key")}
        </div>
        <div className="space-y-1">
          <Label htmlFor="label">라벨</Label>
          <Input id="label" autoComplete="off" {...described("label")} {...form.register("label")} />
          {message("label")}
        </div>
        <div className="space-y-1">
          <Label htmlFor="type">타입</Label>
          <select id="type" className={`h-8 ${box}`} {...described("type")} {...form.register("type")}>
            {TYPES.map(([t, name]) => <option key={t} value={t}>{name}</option>)}
          </select>
          {message("type")}
        </div>
        <div className="flex flex-wrap gap-x-4 gap-y-2">
          <div className="flex items-center gap-2">
            <input id="required" type="checkbox" {...form.register("required")} />
            <Label htmlFor="required">필수</Label>
          </div>
          {k.showInList && (
            <div className="flex items-center gap-2">
              <input id="show_in_list" type="checkbox" {...form.register("show_in_list")} />
              <Label htmlFor="show_in_list">목록에 보임</Label>
            </div>
          )}
        </div>
        {choice(form.watch("type")) && (
          <div className="space-y-1">
            <Label htmlFor="options">선택지(한 줄에 하나)</Label>
            <textarea id="options" rows={4} className={`py-1 ${box}`} {...described("options")} {...form.register("options")} />
            {message("options")}
          </div>
        )}
        <div className="space-y-1">
          <Label htmlFor="sort_order">순서</Label>
          <Input id="sort_order" autoComplete="off" {...described("sort_order")} {...form.register("sort_order")} />
          {message("sort_order")}
        </div>
        <div className="flex flex-wrap gap-2">
          <Button type="submit" aria-disabled={save.pending || undefined} className="aria-disabled:opacity-50">{save.pending ? "처리 중…" : "저장"}</Button>
          {editing && <Button type="button" variant="outline" onClick={cancel}>새로 쓰기</Button>}
        </div>
      </form>
      {/* 대화상자는 폼 밖 — 확인 누름이 React 트리를 따라 폼으로 올라가지 않게 */}
      <AlertDialog open={asking !== null} onOpenChange={(open) => !open && setAsking(null)}>
        <AlertDialogContent>
          <AlertDialogHeader>
            <AlertDialogTitle>{k.text.changeTitle}</AlertDialogTitle>
            <AlertDialogDescription>{k.text.change}</AlertDialogDescription>
          </AlertDialogHeader>
          <AlertDialogFooter>
            <AlertDialogCancel type="button">취소</AlertDialogCancel>
            <AlertDialogAction type="button" onClick={() => asking && save.save(asking)}>확인</AlertDialogAction>
          </AlertDialogFooter>
        </AlertDialogContent>
      </AlertDialog>
    </>
  );
}
