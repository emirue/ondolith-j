import { zodResolver } from "@hookform/resolvers/zod";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { useState } from "react";
import { useForm } from "react-hook-form";
import { Link, Navigate } from "react-router";
import { z } from "zod";
import { api } from "@/shared/api/client";
import type { components } from "@/shared/api/schema";
import { SaveAlert, useSave } from "@/shared/api/useSave";
import { customFieldsSchema, errorSlot, initialValues, slot, toPayload, type FieldValue } from "@/shared/lib/customFields";
import { DISPLAY_NAME_MAX, nameSchema } from "@/shared/lib/siteName";
import { useFocusOnMount } from "@/shared/lib/useFocusOnMount";
import { Button } from "@/shared/ui/button";
import { CustomFieldsForm } from "@/shared/ui/CustomFieldsForm";
import { Input } from "@/shared/ui/input";
import { Label } from "@/shared/ui/label";
import { useMe } from "./useMe";

const meSchema = z.object({ display_name: nameSchema(DISPLAY_NAME_MAX) });

type MeValues = z.infer<typeof meSchema>;
type FieldsValues = { cf: Record<string, FieldValue> };

/** /me — 내 정보(P-108). 로그인 전은 /api/me 의 user 가 null 이다(익명에도 200). 막는 것은 서버다. */
export function MePage() {
  const heading = useFocusOnMount<HTMLHeadingElement>();
  const me = useMe();
  const user = me.data?.user;
  return (
    <main className="mx-auto max-w-lg p-6">
      <h1 ref={heading} tabIndex={-1} className="mb-4 text-2xl font-semibold outline-none">내 정보</h1>
      {me.isError && <p role="alert">내 정보를 불러오지 못했습니다</p>}
      {me.data && !user && <Navigate to="/login?next=%2Fme" replace />}
      {/* 현재 값이 온 뒤에 폼을 그린다. 다시 읽은 값은 values 가 따라가고, 입력 중인 칸은 덮지 않는다 */}
      {user && <MeForm email={user.email ?? ""} displayName={user.display_name ?? ""} />}
    </main>
  );
}

function MeForm({ email, displayName }: { email: string; displayName: string }) {
  const queries = useQueryClient();
  const form = useForm<MeValues>({
    resolver: zodResolver(meSchema),
    values: { display_name: displayName },
    resetOptions: { keepDirtyValues: true },
  });
  const save = useSave({
    send: (body: MeValues) => api.POST("/api/me/display-name", { body }),
    success: "표시 이름을 저장했습니다",
    offline: "서버에 연결하지 못했습니다",
    onSuccess: () => queries.invalidateQueries({ queryKey: ["me"] }),
    focus: (field) => form.setFocus(field as keyof MeValues),
  });
  const error = form.formState.errors.display_name?.message ?? save.fieldErrors.display_name;
  return (
    <>
      <SaveAlert failure={save.failure} focus />
      <div className="mb-4 space-y-1">
        <span className="block text-sm font-medium">이메일</span>
        <p className="[overflow-wrap:anywhere]">{email}</p>
        <p className="text-sm text-muted-foreground">이메일 주소는 바꿀 수 없습니다.</p>
      </div>
      <form onSubmit={form.handleSubmit(save.save)} noValidate className="space-y-4">
        <div className="space-y-1">
          <Label htmlFor="display_name">표시 이름</Label>
          <Input id="display_name" autoComplete="nickname" aria-invalid={error ? true : undefined}
            aria-describedby={error ? "display_name-hint display_name-error" : "display_name-hint"} {...form.register("display_name")} />
          <p id="display_name-hint" className="text-sm text-muted-foreground">{DISPLAY_NAME_MAX}자 이하</p>
          {error && <p id="display_name-error" className="text-sm text-destructive">{error}</p>}
        </div>
        <Button type="submit" aria-disabled={save.pending || undefined} className="aria-disabled:opacity-50">
          {save.pending ? "처리 중…" : "저장"}
        </Button>
      </form>
      <ProfileFields />
      <p className="mt-6 text-sm"><Link to="/me/password" className="underline">비밀번호 변경</Link></p>
      <p className="mt-2 text-sm"><Link to="/me/connections" className="underline">소셜 연결</Link></p>
      <p className="mt-2 text-sm"><Link to="/me/delete" className="underline">회원 탈퇴</Link></p>
    </>
  );
}

/**
 * 회원 항목(2-G 해석 14). 쿼리 키는 ["me"] 아래다 — 로그인·로그아웃이 ["me"] 를 지워 앞 사람의 값이 같은 탭의 다음 사람에게 남지 않는다.
 * 정의가 없으면 절이 없다. 읽기 실패는 role 없는 글자다(표시 이름 저장의 알림과 겹치지 않게).
 * 폼은 저장 성공 뒤에만 새로 연다(fresh) — 표시 이름 저장이 ["me"] 를 다시 읽어도 입력 중인 칸을 덮지 않는다.
 */
function ProfileFields() {
  const queries = useQueryClient();
  const [fresh, setFresh] = useState(0);
  const fields = useQuery({
    queryKey: ["me", "fields"],
    queryFn: async () => {
      const { data, response } = await api.GET("/api/me/fields");
      if (!response.ok || !data) throw new Error(`me fields ${response.status}`);
      return data;
    },
  });
  if (!fields.data) return fields.isError ? <p className="mt-6">회원 항목을 불러오지 못했습니다</p> : null;
  if ((fields.data.fields ?? []).length === 0) return null;
  const saved = async () => {
    await queries.invalidateQueries({ queryKey: ["me", "fields"] });
    setFresh((n) => n + 1);
  };
  return <ProfileForm key={fresh} data={fields.data} saved={saved} />;
}

/** 정의·값은 폼을 연 때의 사본이다(순번 이름과 값이 어긋나지 않게, 2-C 해석 10). 고친 칸만 보낸다 — 손대지 않은 값은 서버 병합이 남긴다. */
function ProfileForm({ data, saved }: { data: components["schemas"]["MyFields"]; saved: () => Promise<void> }) {
  const [cf] = useState(() => {
    const defs = data.fields ?? [];
    return { defs, initial: initialValues(defs, data.values), schema: z.object({ cf: customFieldsSchema(defs) }) };
  });
  const form = useForm<FieldsValues>({ resolver: zodResolver(cf.schema), defaultValues: { cf: cf.initial } });
  const save = useSave({
    send: (values: FieldsValues) => api.POST("/api/me/fields", { body: { custom_fields: toPayload(cf.defs, values.cf, cf.initial) } }),
    success: "회원 항목을 저장했습니다",
    offline: "서버에 연결하지 못했습니다",
    onSuccess: () => void saved(),
    focus: (field) => {
      const i = errorSlot(cf.defs, field);
      if (i === null) document.getElementById("cf-error")?.focus();
      else form.setFocus(`cf.${slot(i)}`);
    },
  });
  return (
    <section className="mt-6">
      <h2 className="mb-2 text-xl font-semibold">회원 항목</h2>
      <form onSubmit={form.handleSubmit(save.save)} noValidate className="space-y-4">
        <SaveAlert failure={save.failure} focus />
        <CustomFieldsForm defs={cf.defs} form={form} errors={save.fieldErrors} changed="회원 항목이 바뀌었습니다. 새로 고침하세요" />
        <Button type="submit" aria-disabled={save.pending || undefined} className="aria-disabled:opacity-50">
          {save.pending ? "처리 중…" : "회원 항목 저장"}
        </Button>
      </form>
    </section>
  );
}
