import { zodResolver } from "@hookform/resolvers/zod";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { useEffect, useState } from "react";
import { useForm, type FieldPath } from "react-hook-form";
import { Link, useParams } from "react-router";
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

type FieldItem = components["schemas"]["FieldItem"];

/** 서버 CustomFields.TYPES 순서. 이름표는 화면 글자다. */
const TYPES = [
  ["text", "한 줄 글"], ["textarea", "여러 줄 글"], ["number", "숫자"], ["select", "하나 고르기"],
  ["checkbox", "체크"], ["multiselect", "여러 개 고르기"], ["date", "날짜"], ["url", "주소"],
] as const;
const typeLabel = (type: string | undefined) => TYPES.find(([t]) => t === type)?.[1] ?? type;
const choice = (type: string) => type === "select" || type === "multiselect";
const CHANGE = "키나 타입을 바꾸면 이미 쓴 글의 값이 화면에 보이지 않거나 새 타입과 맞지 않을 수 있습니다. 값은 지우지 않습니다. 맞지 않는 값은 글 수정 화면에서 빈 칸으로 보이고, 필수 항목이면 다시 입력해야 저장됩니다";

// 서버 BoardFieldsController.errors 와 같은 규칙·문구(편의 — 판정은 서버). 선택지 수·글자·중복·총량은 서버만 본다. 순서는 MenusPage 와 같은 정수 글자
const INT32 = 2147483647;
const RESERVED = ["id", "title", "body", "author_id", "board_id"];
const schema = z.object({
  key: z.string().min(1, "필수입니다").regex(/^[a-z][a-z0-9_]{0,31}$/, "소문자로 시작하는 소문자·숫자·밑줄 32자 이하").refine((v) => !RESERVED.includes(v), "쓸 수 없는 키입니다"),
  label: nameSchema(100),
  type: z.string(),
  required: z.boolean(),
  show_in_list: z.boolean(),
  options: z.string(),
  sort_order: z.string().refine((v) => v === "" || (/^[+-]?\d+$/.test(v) && Math.abs(Number(v)) <= INT32), "정수로 입력하세요"),
});
type Values = z.infer<typeof schema>;

/**
 * /admin/boards/:id/fields(A-306, 스펙 4.5). 목록·추가·고치기·지우기. 판정(board.manage·정의 검사)은 서버다. 필드 POST 셋은 재인증 대상이 아니다(스펙 1.9).
 * 키·타입을 바꾸거나 지워도 글의 값은 남는다 — 화면은 묻고 보낸다(2-C 해석 17).
 */
export function BoardFieldsPage() {
  const { id = "" } = useParams();
  const heading = useFocusOnMount<HTMLHeadingElement>();
  const queries = useQueryClient();
  const [editing, setEditing] = useState<FieldItem | null>(null);
  // 폼은 key 로 새로 마운트한다 — 저장·취소마다 칸·오류·알림이 비워진다(MenusPage 와 같다)
  const [fresh, setFresh] = useState(0);
  const queryKey = ["admin", "board", id, "fields"];
  const fields = useQuery({
    queryKey,
    // 떠나면 지운다 — 로그아웃 뒤 같은 탭의 다른 계정에게 앞 사람의 행이 응답 전에 보이지 않게
    gcTime: 0,
    queryFn: async () => {
      const { data, response } = await api.GET("/api/admin/boards/{id}/fields", { params: { path: { id } } });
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
      <h2 ref={heading} tabIndex={-1} className="mb-2 text-xl font-semibold outline-none">게시판 필드</h2>
      <p className="mb-4"><Link to={`/admin/boards/${id}`} className="underline">게시판 설정</Link></p>
      {fields.isError && <LoadFailure error={fields.error} failed="필드를 불러오지 못했습니다" />}
      {items && (
        <>
          <ul aria-label="필드 목록" className="my-4">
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
                  <DeleteField boardId={id} item={f} deleted={() => {
                    void changed();
                    if (editing?.id === f.id) reset();
                  }} />
                </div>
              </li>
            ))}
          </ul>
          <FieldForm key={editing?.id ?? `new-${fresh}`} boardId={id} editing={editing} done={() => {
            void changed();
            reset();
          }} cancel={reset} />
        </>
      )}
    </>
  );
}

/** 줄마다 확인 단추와 useSave 를 따로 둔다(ConfirmButton 하나에 useSave 하나). */
function DeleteField({ boardId, item, deleted }: { boardId: string; item: FieldItem; deleted: () => void }) {
  const save = useSave({
    send: () => api.POST("/api/admin/boards/{id}/fields/{fieldId}/delete", { params: { path: { id: boardId, fieldId: item.id ?? "" } } }),
    success: "필드를 지웠습니다",
    onSuccess: deleted,
  });
  return <ConfirmButton label="지우기" title="필드를 지울까요?" description="이미 쓴 글의 값은 남고 화면에만 보이지 않습니다" destructive save={save} values={null} />;
}

function FieldForm({ boardId, editing, done, cancel }: { boardId: string; editing: FieldItem | null; done: () => void; cancel: () => void }) {
  const form = useForm<Values>({
    resolver: zodResolver(schema),
    defaultValues: editing
      ? { key: editing.key ?? "", label: editing.label ?? "", type: editing.type ?? "text", required: editing.required === true, show_in_list: editing.show_in_list === true, options: (editing.options ?? []).join("\n"), sort_order: String(editing.sort_order ?? 0) }
      : { key: "", label: "", type: "text", required: false, show_in_list: false, options: "", sort_order: "" },
  });
  useEffect(() => {
    if (editing) form.setFocus("key");
  }, []);
  // 키·타입을 바꾼 저장은 검사를 지난 뒤 묻는다(해석 17). 단추와 Enter 가 같은 길이다
  const [asking, setAsking] = useState<Values | null>(null);
  const save = useSave<Values, components["schemas"]["FieldCreated"]>({
    send: (v) => {
      const body = {
        key: v.key, label: v.label, type: v.type, required: v.required, show_in_list: v.show_in_list,
        options: choice(v.type) ? v.options.split("\n").map(stripSiteName).filter((o) => o !== "") : [],
        sort_order: v.sort_order === "" ? 0 : Number(v.sort_order),
      };
      return editing?.id === undefined
        ? api.POST("/api/admin/boards/{id}/fields", { params: { path: { id: boardId } }, body })
        : api.POST("/api/admin/boards/{id}/fields/{fieldId}", { params: { path: { id: boardId, fieldId: editing.id } }, body });
    },
    success: "필드를 저장했습니다",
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
      <h3 className="mb-2 text-lg font-semibold">{editing ? "필드 고치기" : "새 필드"}</h3>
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
          <div className="flex items-center gap-2">
            <input id="show_in_list" type="checkbox" {...form.register("show_in_list")} />
            <Label htmlFor="show_in_list">목록에 보임</Label>
          </div>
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
            <AlertDialogTitle>필드를 바꿀까요?</AlertDialogTitle>
            <AlertDialogDescription>{CHANGE}</AlertDialogDescription>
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
