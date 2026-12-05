import { zodResolver } from "@hookform/resolvers/zod";
import { useQueryClient } from "@tanstack/react-query";
import { useForm } from "react-hook-form";
import { Link, Navigate } from "react-router";
import { z } from "zod";
import { api } from "@/shared/api/client";
import { SaveAlert, useSave } from "@/shared/api/useSave";
import { DISPLAY_NAME_MAX, nameSchema } from "@/shared/lib/siteName";
import { useFocusOnMount } from "@/shared/lib/useFocusOnMount";
import { Button } from "@/shared/ui/button";
import { Input } from "@/shared/ui/input";
import { Label } from "@/shared/ui/label";
import { useMe } from "./useMe";

const meSchema = z.object({ display_name: nameSchema(DISPLAY_NAME_MAX) });

type MeValues = z.infer<typeof meSchema>;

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
      <p className="mt-6 text-sm"><Link to="/me/password" className="underline">비밀번호 변경</Link></p>
    </>
  );
}
