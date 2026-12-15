import { zodResolver } from "@hookform/resolvers/zod";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { Fragment, useEffect, useId, useRef, useState } from "react";
import { useForm } from "react-hook-form";
import { useNavigate, useParams } from "react-router";
import { z } from "zod";
import { useMe } from "@/features/auth/useMe";
import { useSite } from "@/features/home/useSite";
import { api } from "@/shared/api/client";
import { LoadError, LoadFailure } from "@/shared/api/load";
import type { components } from "@/shared/api/schema";
import { SaveAlert, useSave } from "@/shared/api/useSave";
import { DISPLAY_NAME_MAX, nameSchema } from "@/shared/lib/siteName";
import { useFocusOnMount } from "@/shared/lib/useFocusOnMount";
import { Button } from "@/shared/ui/button";
import { ConfirmButton } from "@/shared/ui/confirm";
import { CustomFieldValue } from "@/shared/ui/CustomFieldValue";
import { Input } from "@/shared/ui/input";
import { Label } from "@/shared/ui/label";

type RoleRef = components["schemas"]["RoleRef"];
/** 성공했다. gone 이면 연 단추가 다시 읽은 화면에서 사라진다. */
type Done = (gone: boolean) => void;

const nameFormSchema = z.object({ display_name: nameSchema(DISPLAY_NAME_MAX) });
type NameValues = z.infer<typeof nameFormSchema>;

const UNVERIFIED = "이메일 주소를 확인하지 않은 계정입니다. 역할을 주기 전에 본인인지 따로 확인하세요.";
const UNVERIFIED_LOGIN = "이메일 인증이 켜져 있는 동안에는 확인을 마치기 전까지 로그인할 수 없습니다.";

/**
 * /admin/users/:id — 사용자 상세(A-402)와 역할 부여·빼기(A-405). 생성 알림이 이 주소에서 보이므로 다른 주소로 옮기지 않는다.
 * 단추마다 부품과 useSave 를 따로 둔다(ConfirmButton 하나에 useSave 하나). /api/me 가 실패하면 단추만 숨긴다(사용자 목록과 같다).
 */
export function UserDetailPage() {
  const { id = "" } = useParams();
  const heading = useFocusOnMount<HTMLHeadingElement>();
  const me = useMe().data;
  const can = me?.can;
  const queries = useQueryClient();
  const user = useQuery({
    queryKey: ["admin", "user", id],
    // 떠나면 지운다 — 로그아웃 뒤 같은 탭의 다른 계정에게 앞 사람의 행이 응답 전에 보이지 않게
    gcTime: 0,
    queryFn: async () => {
      const { data, response } = await api.GET("/api/admin/users/{id}", { params: { path: { id } } });
      if (!response.ok || !data) throw new LoadError(response.status);
      return data;
    },
  });
  // 연 단추가 사라지면(비활성↔활성, 빼기, 마지막 역할 부여) Radix 가 초점을 돌릴 곳이 없다 — 다시 읽은 화면을 그린 뒤 h2 로.
  // 다시 읽기가 Radix 의 초점 복귀보다 먼저 와도 늦게 와도 그린 뒤라 같다
  const lost = useRef(false);
  useEffect(() => {
    if (!lost.current) return;
    lost.current = false;
    heading.current?.focus();
  }, [user.dataUpdatedAt]);
  const done: Done = (gone) => {
    if (gone) lost.current = true;
    queries.invalidateQueries({ queryKey: ["admin", "user", id] });
    queries.invalidateQueries({ queryKey: ["admin", "users"] });
  };

  const u = user.data;
  // 이메일 인증 시각이 없는 계정(비밀번호가 있는 것만 — 링크 방식 미완료는 비밀번호 줄이 말한다). 역할 부여 칸의 설명에도 잇는다
  const warned = u?.email_verified_at === null && u.password_set === true;
  const assign = can?.["role.assign"] === true;
  const held = new Set(u?.roles?.map((r) => r.id));
  const assignable = new Set(u?.assignable_roles?.map((r) => r.id));
  const options = (u?.assignable_roles ?? []).filter((r) => !held.has(r.id));
  return (
    <>
      <h2 ref={heading} tabIndex={-1} className="mb-4 text-xl font-semibold outline-none">사용자 상세</h2>
      {user.isError && <LoadFailure error={user.error} failed="사용자를 불러오지 못했습니다" />}
      {u && (
        <>
          {warned && <UnverifiedWarning />}
          <dl className="grid grid-cols-[auto_1fr] gap-x-4 gap-y-1 text-sm">
            <dt>이메일</dt>
            <dd>{u.email}</dd>
            <dt>표시 이름</dt>
            <dd className="[overflow-wrap:anywhere]">{u.display_name}</dd>
            <dt>상태</dt>
            <dd>{u.is_active ? "활성" : "비활성"}</dd>
            <dt>비밀번호</dt>
            <dd>
              {u.password_set === true
                ? "정함"
                : `아직 정하지 않음 — 메일의 링크를 기다립니다. ${u.can_reset_password === true ? "메일이 닿지 않았으면 「비밀번호 재설정」으로 다시 보내세요." : "주인에게 「비밀번호 찾기」를 안내하세요."}`}
            </dd>
            <dt>만든 날</dt>
            <dd>{u.created_at && new Date(u.created_at).toLocaleDateString()}</dd>
          </dl>
          {/* 회원 항목(2-G 해석 16) — 지금 정의된 항목의 값만, 읽기 전용. 값은 글자로만, url 은 linkHref 를 지난 것만 링크 */}
          {(u.custom_fields ?? []).length > 0 && (
            <>
              <h3 className="mt-6 mb-2 font-semibold">회원 항목</h3>
              <dl className="grid grid-cols-[auto_1fr] gap-x-4 gap-y-1 text-sm">
                {(u.custom_fields ?? []).map((f) => (
                  <Fragment key={f.key}>
                    <dt className="[overflow-wrap:anywhere]">{f.label}</dt>
                    <dd className="min-w-0 [overflow-wrap:anywhere]"><CustomFieldValue type={f.type} value={f.value} /></dd>
                  </Fragment>
                ))}
              </dl>
            </>
          )}
          {can?.["user.update"] === true && <DisplayNameForm id={id} value={u.display_name ?? ""} done={done} />}
          {/* key — 상태가 바뀌면 새 단추와 새 useSave(앞 동작의 done·failure 를 넘기지 않는다) */}
          {can?.["user.update"] === true && <StatusButton key={String(u.is_active)} id={id} active={u.is_active === true} done={done} />}
          {/* 화면은 자기 id 를 모른다 — 저장된 이메일 글자로 가린다. 막는 것은 서버 403 이다(3-J 계획 해석 7) */}
          {can?.["user.delete"] === true && me?.user?.email !== u.email && <DeleteButton id={id} />}
          {/* 자기 계정·R6 은 서버가 늘 거절한다 — can_reset_password 가 참일 때만 그린다(1-C1 M-12 선례). 상태가 바뀌면 새 단추 */}
          {u.can_reset_password === true && <ResetPasswordButton key={`reset-${u.is_active}`} id={id} active={u.is_active === true} done={done} />}
          <h3 className="mt-6 mb-2 font-semibold">역할</h3>
          <ul aria-label="가진 역할" className="space-y-1">
            {(u.roles ?? []).map((r) => (
              <li key={r.id} className="flex items-center gap-2">
                {r.name}
                {/* m-11: 서버는 비-superuser 에게 superuser 역할을 assignable_roles 에서 뺀다 — R3 이 늘 거절하는 단추를 그리지 않는다 */}
                {assign && (!r.is_superuser || assignable.has(r.id)) && <RevokeRole id={id} role={r} done={done} />}
              </li>
            ))}
          </ul>
          {assign && options.length > 0 && <GrantRole id={id} options={options} done={done} warned={warned} />}
        </>
      )}
    </>
  );
}

/** 인증이 켜져 있으면(확인 전 계정은 로그인하지 못한다) 한 문장을 잇는다 — /api/site 를 경고가 있을 때만 읽는다(스펙 7.6). */
function UnverifiedWarning() {
  const verifyOn = useSite().data?.email_verification_required === true;
  return <p id="unverified" className="mb-2 text-sm">{UNVERIFIED}{verifyOn && ` ${UNVERIFIED_LOGIN}`}</p>;
}

/** A-402 표시 이름 수정. 확인·재인증 없음. 알림은 초점을 옮기지 않는다(관리 화면). 처음 값이 온 뒤 그리므로 defaultValues 가 현재 값이다. */
function DisplayNameForm({ id, value, done }: { id: string; value: string; done: Done }) {
  const queries = useQueryClient();
  const form = useForm<NameValues>({ resolver: zodResolver(nameFormSchema), defaultValues: { display_name: value } });
  const save = useSave({
    send: (body: NameValues) => api.POST("/api/admin/users/{id}/display-name", { params: { path: { id } }, body }),
    success: "표시 이름을 저장했습니다",
    offline: "서버에 연결하지 못했습니다",
    onSuccess: () => {
      done(false);
      // 본인 이름이면 머리글·/me 의 캐시가 낡는다 — /api/me 에 id 가 없어 본인 판정 대신 늘 다시 읽는다(GET 한 번)
      queries.invalidateQueries({ queryKey: ["me"] });
    },
    focus: (field) => form.setFocus(field as keyof NameValues),
  });
  const error = form.formState.errors.display_name?.message ?? save.fieldErrors.display_name;
  return (
    <form onSubmit={form.handleSubmit(save.save)} noValidate className="my-4 max-w-lg space-y-2">
      <SaveAlert failure={save.failure} />
      <div className="space-y-1">
        <Label htmlFor="display_name">표시 이름</Label>
        <Input id="display_name" autoComplete="off" aria-invalid={error ? true : undefined} aria-describedby={error ? "display_name-error" : undefined} {...form.register("display_name")} />
        {error && <p id="display_name-error" className="text-sm text-destructive">{error}</p>}
      </div>
      <Button type="submit" aria-disabled={save.pending || undefined} className="aria-disabled:opacity-50">
        {save.pending ? "처리 중…" : "표시 이름 저장"}
      </Button>
    </form>
  );
}

function StatusButton({ id, active, done }: { id: string; active: boolean; done: Done }) {
  const path = { params: { path: { id } } };
  const save = useSave({
    send: () => (active ? api.POST("/api/admin/users/{id}/deactivate", path) : api.POST("/api/admin/users/{id}/activate", path)),
    success: active ? "사용자를 비활성화했습니다" : "사용자를 활성화했습니다",
    onSuccess: () => done(true),
  });
  return (
    <div className="my-4">
      {active ? (
        <ConfirmButton label="비활성화" title="사용자를 비활성화할까요?" description="이 계정의 모든 세션이 끝납니다" destructive save={save} values={null} />
      ) : (
        <ConfirmButton label="활성화" title="사용자를 활성화할까요?" save={save} values={null} />
      )}
    </div>
  );
}

/** A-402 삭제(3-J PJ-2). 되돌릴 수 없다 — 묻고, 재인증은 서버가 묻는다. 지운 사용자를 다시 읽지 않고 목록으로 가서 알린다. */
function DeleteButton({ id }: { id: string }) {
  const navigate = useNavigate();
  const queries = useQueryClient();
  const save = useSave({
    send: () => api.POST("/api/admin/users/{id}/delete", { params: { path: { id } } }),
    success: "사용자를 삭제했습니다",
    noticePath: () => "/admin/users",
    onSuccess: () => {
      queries.invalidateQueries({ queryKey: ["admin", "users"] });
      navigate("/admin/users");
    },
  });
  return (
    <div className="my-4">
      <ConfirmButton
        label="삭제"
        title="사용자를 삭제할까요?"
        description="되돌릴 수 없습니다. 쓴 글·댓글은 남고 작성자는 「이름 없음」이 됩니다. 결제 실패·취소된 주문을 포함해 주문 기록이 있으면 지울 수 없습니다 — 비활성화하세요."
        destructive
        save={save}
        values={null}
      />
    </div>
  );
}

function ResetPasswordButton({ id, active, done }: { id: string; active: boolean; done: Done }) {
  const site = useSite();
  const save = useSave({
    send: () => api.POST("/api/admin/users/{id}/reset-password", { params: { path: { id } } }),
    success: active ? "비밀번호를 재설정했습니다. 계정 주인에게 메일을 보냅니다." : "비밀번호를 비웠습니다. 비활성 계정이라 메일은 보내지 않았습니다.",
    onSuccess: () => done(false), // 단추는 남고 password_set 만 바뀐다
  });
  // 정확히 false 일 때만 막는다 — 서버 409 가 다시 막는다
  if (site.data?.mail_available === false) return <p className="my-4 text-sm">메일 설정이 없어 비밀번호 재설정을 쓸 수 없습니다(관리자 메뉴 「메일 설정」).</p>;
  return (
    <div className="my-4">
      <ConfirmButton
        label="비밀번호 재설정"
        title="비밀번호를 재설정할까요?"
        description={
          active
            ? "이 사용자의 로그인이 모두 끊기고 비밀번호가 비워집니다. 계정 주인에게 새 비밀번호를 정하는 메일을 보냅니다(링크 30분)."
            : "이 사용자의 로그인이 모두 끊기고 비밀번호가 비워집니다. 비활성 계정이라 메일은 보내지 않습니다. 활성화한 뒤 주인이 비밀번호 찾기로 정합니다."
        }
        destructive
        save={save}
        values={null}
      />
    </div>
  );
}

function RevokeRole({ id, role, done }: { id: string; role: RoleRef; done: Done }) {
  const save = useSave({
    send: (body: { role_id?: string }) => api.POST("/api/admin/users/{id}/roles/revoke", { params: { path: { id } }, body }),
    success: "역할을 뺐습니다",
    onSuccess: () => done(true),
  });
  return <ConfirmButton label="빼기" title="역할을 뺄까요?" description={`이 사용자에게서 ${role.name} 역할을 뺍니다`} destructive save={save} values={{ role_id: role.id }} />;
}

function GrantRole({ id, options, done, warned }: { id: string; options: RoleRef[]; done: Done; warned: boolean }) {
  const field = useId();
  const select = useRef<HTMLSelectElement>(null);
  const [picked, setPicked] = useState<string>();
  // 부여한 역할은 다시 읽은 목록에서 빠진다 — 고른 값이 없어졌으면 첫 항목(빠진 값을 다시 보내지 않게)
  const value = options.find((o) => o.id === picked)?.id ?? options[0]?.id;
  const save = useSave({
    send: (body: { role_id?: string }) => api.POST("/api/admin/users/{id}/roles", { params: { path: { id } }, body }),
    success: "역할을 부여했습니다",
    onSuccess: () => done(options.length === 1),
    focus: () => select.current?.focus(),
  });
  const error = save.fieldErrors.role_id;
  const described = [error && `${field}-error`, warned && "unverified"].filter(Boolean).join(" ") || undefined;
  return (
    <div className="mt-4 flex items-end gap-2">
      <div className="space-y-1">
        <Label htmlFor={field}>줄 역할</Label>
        <select
          ref={select}
          id={field}
          value={value}
          onChange={(e) => setPicked(e.target.value)}
          className="h-9 rounded-md border px-2"
          aria-invalid={error ? true : undefined}
          aria-describedby={described}
        >
          {options.map((o) => <option key={o.id} value={o.id}>{o.name}</option>)}
        </select>
        {error && <p id={`${field}-error`} className="text-sm text-destructive">{error}</p>}
      </div>
      <ConfirmButton label="부여" title="역할을 부여할까요?" save={save} values={{ role_id: value }} describedBy={described} />
    </div>
  );
}
