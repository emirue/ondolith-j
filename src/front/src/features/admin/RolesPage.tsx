import { useQuery, useQueryClient } from "@tanstack/react-query";
import { useEffect, useId, useRef, useState } from "react";
import { useMe } from "@/features/auth/useMe";
import { api } from "@/shared/api/client";
import { LoadError, LoadFailure } from "@/shared/api/load";
import type { components } from "@/shared/api/schema";
import { useSave } from "@/shared/api/useSave";
import { useFocusOnMount } from "@/shared/lib/useFocusOnMount";
import { ConfirmButton } from "@/shared/ui/confirm";
import { Label } from "@/shared/ui/label";

type RoleView = components["schemas"]["RoleView"];
type BoardRef = components["schemas"]["BoardRef"];
type ActiveTheme = components["schemas"]["ActiveTheme"];
/** 성공했다. gone 이면 연 단추가 다시 읽은 화면에서 사라진다. */
type Done = (gone: boolean) => void;
/** 권한 키의 보이는 글자 */
type KeyText = (key: string) => string;

/**
 * /admin/roles — 역할과 권한(A-403·A-404). superuser 역할은 편집할 수 없다(R5).
 * 모두가 갖는 역할(visitor_only)의 고르기에는 방문자 권한만 둔다 — 나머지는 R9 가 늘 거절한다.
 * 범위 가능 권한(scoped)은 게시판을 골라 줄 수 있다. theme.edit_content 는 켜진 테마의 화면 하나로 줄 수 있다(화면 목록·테마 키는 서버가 준다, 6-J3).
 * 부여 줄은 (키, 게시판, 테마 키, 테마 화면)이고, 빼기는 그 줄의 board_id·theme_key·theme_screen 만 보낸다(전역 줄은 보내지 않는다).
 * 단추마다 부품과 useSave 를 따로 둔다(ConfirmButton 하나에 useSave 하나). /api/me 가 실패하면 단추만 숨긴다(사용자 목록과 같다).
 * 사이트 키(site.*)는 키 옆에 사이트가 붙인 이름을 보인다(사이트 확장 스펙 PR2) — 코어 키는 키 그대로다.
 */
export function RolesPage() {
  const heading = useFocusOnMount<HTMLHeadingElement>();
  const manage = useMe().data?.can?.["role.manage"] === true;
  const queries = useQueryClient();
  const roles = useQuery({
    queryKey: ["admin", "roles"],
    // 떠나면 지운다 — 로그아웃 뒤 같은 탭의 다른 계정에게 앞 사람의 행이 응답 전에 보이지 않게
    gcTime: 0,
    queryFn: async () => {
      const { data, response } = await api.GET("/api/admin/roles");
      if (!response.ok || !data) throw new LoadError(response.status);
      return data;
    },
  });
  // 연 단추가 사라지면(빼기, 마지막 권한 부여) Radix 가 초점을 돌릴 곳이 없다 — 다시 읽은 화면을 그린 뒤 h2 로
  const lost = useRef(false);
  useEffect(() => {
    if (!lost.current) return;
    lost.current = false;
    heading.current?.focus();
  }, [roles.dataUpdatedAt]);
  const done: Done = (gone) => {
    if (gone) lost.current = true;
    queries.invalidateQueries({ queryKey: ["admin", "roles"] });
    // 자기 역할의 권한이면 메뉴·단추가 바로 바뀌게(1-C2 스펙 7.4 (h))
    queries.invalidateQueries({ queryKey: ["me"] });
  };

  const perms = roles.data?.permissions ?? [];
  const all = perms.map((p) => p.key ?? "");
  const visitor = perms.filter((p) => p.visitor === true).map((p) => p.key ?? "");
  const scoped = new Set(perms.filter((p) => p.scoped === true).map((p) => p.key ?? ""));
  const boards = roles.data?.boards ?? [];
  const theme = roles.data?.theme;
  const siteNames = new Map(perms.filter((p) => p.key?.startsWith("site.")).map((p) => [p.key, p.description]));
  const label: KeyText = (k) => (siteNames.has(k) ? `${k} (${siteNames.get(k)})` : k);
  return (
    <>
      <h2 ref={heading} tabIndex={-1} className="mb-4 text-xl font-semibold outline-none">역할</h2>
      {roles.isError && <LoadFailure error={roles.error} failed="역할을 불러오지 못했습니다" />}
      {roles.data?.roles?.map((r) => <RoleSection key={r.id} role={r} all={r.visitor_only ? visitor : all} scoped={scoped} boards={boards} theme={theme} manage={manage} done={done} label={label} />)}
    </>
  );
}

function RoleSection({ role, all, scoped, boards, theme, manage, done, label }: { role: RoleView; all: string[]; scoped: Set<string>; boards: BoardRef[]; theme?: ActiveTheme; manage: boolean; done: Done; label: KeyText }) {
  const title = useId();
  const id = role.id ?? "";
  const grants = role.permissions ?? [];
  // 전역으로 가진 키만 뺀다 — 범위(게시판·테마 화면)로만 가진 키는 다른 범위나 전역으로 다시 줄 수 있다
  const held = new Set(grants.filter((g) => g.board_id == null && g.theme_screen == null).map((g) => g.key));
  const options = all.filter((k) => !held.has(k));
  return (
    <section aria-labelledby={title} className="mb-6">
      <h3 id={title} className="font-semibold">{role.name}</h3>
      <p className="mb-2 text-sm">{role.description}</p>
      {role.is_superuser ? (
        <p className="text-sm">모든 권한(편집할 수 없음)</p>
      ) : (
        <>
          <ul aria-label="권한" className="space-y-1 text-sm">
            {grants.map((g) => (
              <li key={`${g.key}|${g.board_id ?? ""}|${g.theme_key ?? ""}|${g.theme_screen ?? ""}`} className="flex items-center gap-2">
                <span>{label(g.key ?? "")}</span>
                {g.board_id != null && <span>(게시판: {g.board_name})</span>}
                {g.theme_screen != null && <span>(테마 화면: {g.theme_key}/{g.theme_screen})</span>}
                {/* 6-J3: 다른 테마에서 준 화면 범위는 남되 효력이 없다 — R9 의 「빼세요」와 다르다 */}
                {g.theme_key != null && g.theme_key !== theme?.key && <span>켜진 테마가 아니라 효력 없음 — 그 테마를 켜면 돌아옵니다</span>}
                {/* 이름은 유일하지 않다 — 주소로 가른다(slug 는 boards 에서) */}
                {g.board_id != null && <span>/board/{boards.find((b) => b.id === g.board_id)?.slug}</span>}
                {/* R9: 모두가 갖는 역할(anonymous·member)의 방문자 권한 밖 부여 — 서버가 효력을 정한다 */}
                {g.effective === false && <span className="text-destructive">효력 없음 — 빼세요</span>}
                {manage && <RevokePermission id={id} permission={g.key ?? ""} boardId={g.board_id} boardName={g.board_name} themeKey={g.theme_key} themeScreen={g.theme_screen} done={done} />}
              </li>
            ))}
          </ul>
          {manage && options.length > 0 && <GrantPermission id={id} options={options} scoped={scoped} boards={boards} theme={theme} done={done} label={label} />}
        </>
      )}
    </section>
  );
}

function RevokePermission({ id, permission, boardId, boardName, themeKey, themeScreen, done }: { id: string; permission: string; boardId?: string | null; boardName?: string | null; themeKey?: string | null; themeScreen?: string | null; done: Done }) {
  const save = useSave({
    send: (body: { permission?: string; board_id?: string; theme_key?: string; theme_screen?: string }) => api.POST("/api/admin/roles/{id}/permissions/revoke", { params: { path: { id } }, body }),
    success: "권한을 뺐습니다",
    onSuccess: () => done(true),
  });
  const where = boardId ? `(게시판: ${boardName})` : themeScreen ? `(테마 화면: ${themeKey}/${themeScreen})` : "";
  // 전역 줄은 board_id·theme_key·theme_screen 칸이 없다(JSON 에서 빠진다) — 서버 ④ 는 그 줄만 지운다
  return <ConfirmButton label="빼기" title="권한을 뺄까요?" description={`이 역할에서 ${permission}${where} 권한을 뺍니다`} destructive save={save} values={{ permission, board_id: boardId ?? undefined, theme_key: themeKey ?? undefined, theme_screen: themeScreen ?? undefined }} />;
}

function GrantPermission({ id, options, scoped, boards, theme, done, label }: { id: string; options: string[]; scoped: Set<string>; boards: BoardRef[]; theme?: ActiveTheme; done: Done; label: KeyText }) {
  const field = useId();
  const boardField = useId();
  const screenField = useId();
  const select = useRef<HTMLSelectElement>(null);
  const boardSelect = useRef<HTMLSelectElement>(null);
  const screenSelect = useRef<HTMLSelectElement>(null);
  const [picked, setPicked] = useState<string>();
  const [pickedBoard, setPickedBoard] = useState("");
  const [pickedScreen, setPickedScreen] = useState("");
  const queries = useQueryClient();
  // 부여한 권한은 다시 읽은 목록에서 빠진다 — 고른 값이 없어졌으면 첫 항목(빠진 값을 다시 보내지 않게)
  const value = options.includes(picked ?? "") ? picked : options[0];
  // 게시판 고르기는 범위 가능 키에만 — 범위 불가 키로 바꾸면 앞서 고른 게시판을 보내지 않는다. 「모든 게시판」(빈 값)은 전역 부여
  const scope = scoped.has(value ?? "");
  const board = scope && boards.some((b) => b.id === pickedBoard) ? pickedBoard : "";
  // 테마 화면 고르기는 theme.edit_content 에만, 켜진 테마가 화면을 선언했을 때만. 「모든 화면」(빈 값)은 전역 부여. 키를 바꾸면 고른 화면을 보내지 않는다
  const screens = value === "theme.edit_content" ? (theme?.screens ?? []) : [];
  const screen = screens.some((s) => s.key === pickedScreen) ? pickedScreen : "";
  const save = useSave({
    send: async (body: { permission?: string; board_id?: string; theme_key?: string; theme_screen?: string }) => {
      const sent = await api.POST("/api/admin/roles/{id}/permissions", { params: { path: { id } }, body });
      // 그 사이 테마가 바뀌었다 — 화면 고르기를 새 테마로 다시 읽는다. 칸 오류 안내는 useSave 가 남긴다(6-J3 독립 검토 M-2)
      if (sent.response.status === 422 && (sent.error as { errors?: Record<string, string> } | undefined)?.errors?.theme_key) {
        void queries.invalidateQueries({ queryKey: ["admin", "roles"] });
      }
      return sent;
    },
    success: "권한을 부여했습니다",
    // 범위 부여는 키를 고르기에 남긴다 — 마지막 항목을 전역으로 줄 때만 단추가 사라진다
    onSuccess: () => done(options.length === 1 && !board && !screen),
    focus: (f) => (f === "board_id" ? boardSelect : f === "theme_key" || f === "theme_screen" ? screenSelect : select).current?.focus(),
  });
  const error = save.fieldErrors.permission;
  const boardError = scope ? save.fieldErrors.board_id : undefined;
  const screenError = screens.length > 0 ? (save.fieldErrors.theme_screen ?? save.fieldErrors.theme_key) : undefined;
  const describedBy = [error && `${field}-error`, boardError && `${boardField}-error`, screenError && `${screenField}-error`].filter(Boolean).join(" ") || undefined;
  return (
    <div className="mt-2 flex items-end gap-2">
      <div className="space-y-1">
        <Label htmlFor={field}>줄 권한</Label>
        <select
          ref={select}
          id={field}
          value={value}
          onChange={(e) => setPicked(e.target.value)}
          className="h-9 rounded-md border px-2"
          aria-invalid={error ? true : undefined}
          aria-describedby={error ? `${field}-error` : undefined}
        >
          {options.map((k) => <option key={k} value={k}>{label(k)}</option>)}
        </select>
        {error && <p id={`${field}-error`} className="text-sm text-destructive">{error}</p>}
      </div>
      {scope && (
        <div className="space-y-1">
          <Label htmlFor={boardField}>게시판</Label>
          <select
            ref={boardSelect}
            id={boardField}
            value={board}
            onChange={(e) => setPickedBoard(e.target.value)}
            className="h-9 rounded-md border px-2"
            aria-invalid={boardError ? true : undefined}
            aria-describedby={boardError ? `${boardField}-error` : undefined}
          >
            <option value="">모든 게시판</option>
            {boards.map((b) => <option key={b.id} value={b.id}>{`${b.name} (/board/${b.slug})`}</option>)}
          </select>
          {boardError && <p id={`${boardField}-error`} className="text-sm text-destructive">{boardError}</p>}
        </div>
      )}
      {screens.length > 0 && (
        <div className="space-y-1">
          <Label htmlFor={screenField}>테마 화면</Label>
          <select
            ref={screenSelect}
            id={screenField}
            value={screen}
            onChange={(e) => setPickedScreen(e.target.value)}
            className="h-9 rounded-md border px-2"
            aria-invalid={screenError ? true : undefined}
            aria-describedby={screenError ? `${screenField}-error` : undefined}
          >
            <option value="">모든 화면</option>
            {screens.map((s) => <option key={s.key} value={s.key}>{`${s.title} (${s.key})`}</option>)}
          </select>
          {screenError && <p id={`${screenField}-error`} className="text-sm text-destructive">{screenError}</p>}
        </div>
      )}
      <ConfirmButton label="부여" title="권한을 부여할까요?" save={save} values={{ permission: value, board_id: board || undefined, theme_key: screen ? theme?.key : undefined, theme_screen: screen || undefined }} describedBy={describedBy} />
    </div>
  );
}
