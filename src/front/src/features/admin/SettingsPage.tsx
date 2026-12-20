import { zodResolver } from "@hookform/resolvers/zod";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { useEffect, useId, useRef, useState } from "react";
import { useForm } from "react-hook-form";
import { z } from "zod";
import { useMe } from "@/features/auth/useMe";
import { useHome } from "@/features/home/useHome";
import { useSite } from "@/features/home/useSite";
import { api } from "@/shared/api/client";
import type { components } from "@/shared/api/schema";
import { useSave } from "@/shared/api/useSave";
import { BUSINESS, missingRequired, type BusinessKey } from "@/shared/lib/business";
import { siteNameSchema } from "@/shared/lib/siteName";
import { useFocusOnMount } from "@/shared/lib/useFocusOnMount";
import { Button } from "@/shared/ui/button";
import { ConfirmButton } from "@/shared/ui/confirm";
import { Input } from "@/shared/ui/input";
import { Label } from "@/shared/ui/label";
// 순환 import 다(AdminLayout 이 이 화면을 표에 넣는다). 표는 그릴 때만 읽어 모듈 평가 차례와 상관없다
import { ADMIN_SCREENS } from "./AdminLayout";
import { PhotoField } from "./PhotoField";
import { TurnstileSettings } from "./TurnstileSettings";

type Site = components["schemas"]["Site"];

const settingsSchema = z.object({
  name: siteNameSchema,
  email_verification_required: z.boolean(),
  signup_method: z.enum(["link", "password"]),
  signup_closed: z.boolean(),
  // 사업자 칸은 서버가 검사한다(200자·제어 문자). 422 의 errors["business.<키>"] 가 칸 이름과 같아 그 칸 옆에 보인다
  business: z.object(Object.fromEntries(BUSINESS.map((f) => [f.key, z.string()])) as Record<BusinessKey, z.ZodString>),
  // 메뉴 숨김(FR-720). 고를 수 있는 키는 서버가 정한다(/api/site 의 menu_choices). 422 의 errors.hidden_menus 는 묶음 옆
  hidden_menus: z.array(z.string()),
  // 로고·파비콘(6-I) 빼기. 고른 파일은 폼 밖 상태다(값은 저장할 때 올려 받은 사진 id)
  remove_logo: z.boolean(),
  remove_favicon: z.boolean(),
  // 카카오맵 JavaScript 키(6-H). 꼴은 서버가 본다(422 errors.kakao_map_key)
  kakao_map_key: z.string(),
  // 홈 소개 페이지의 주소(홈 스펙 3절). 꼴·발행 여부는 서버가 본다(422 errors.home_page)
  home_page: z.string(),
});

type SettingsValues = z.infer<typeof settingsSchema>;

type Photo = "logo" | "favicon";

const METHODS = [
  { value: "link", label: "메일 링크로 비밀번호 정하기", note: "가입한 사람은 메일의 링크를 열어 비밀번호를 정하면 가입이 끝납니다." },
  { value: "password", label: "가입 폼에서 비밀번호 받기", note: "가입한 사람은 메일의 링크를 열고 그 비밀번호를 넣어야 로그인할 수 있습니다." },
] as const;

/** /admin/settings — 사이트 설정(A-201). 메뉴 숨김은 편의다 — 권한이 없으면 폼 대신 안내, 막는 것은 서버다. */
export function SettingsPage() {
  const heading = useFocusOnMount<HTMLHeadingElement>();
  const me = useMe();
  const site = useSite();
  const home = useHome();
  return (
    <>
      <h2 ref={heading} tabIndex={-1} className="mb-4 text-xl font-semibold outline-none">사이트 설정</h2>
      {me.isPending ? null : me.isError ? (
        // M-10: can 을 모르는 것이지 권한이 없는 것이 아니다
        <p role="alert">사이트 설정을 불러오지 못했습니다</p>
      ) : me.data?.can?.["settings.update"] !== true ? (
        <p>권한이 없습니다</p>
      ) : site.data && !home.isPending ? (
        // 처음 값이 온 뒤에 폼을 그린다(defaultValues 는 첫 그리기 값만 쓴다). 저장 뒤 다시 읽기가 실패해도 폼은 남는다
        <>
          <SettingsForm site={site.data} homeSlug={home.data?.page?.slug ?? ""} canUpload={me.data?.can?.["page.update"] === true} />
          <SiteTypeCard type={site.data.type === "shop" ? "shop" : "cms"} />
          <TurnstileSettings />
        </>
      ) : (
        site.isError && <p role="alert">사이트 설정을 불러오지 못했습니다</p>
      )}
    </>
  );
}

/**
 * 인증·방식·가입 닫기의 처음 값은 /api/site 의 원래 값이다(signup_open 은 메일 상태가 섞인 계산값이라 쓰지 않는다). 없으면 서버 기본 — 켬·링크·받음.
 * 설명은 지금 폼 값을 저장된 값과 견줘 바뀐다(끌 때·켤 때 경고). 끄는 저장의 재인증은 서버가 물을 때만 대화상자로 열린다(ConfirmButton submit).
 * 로고·파비콘은 검색 노출(SeoPage)의 대표 이미지와 같다: A-310 사진 올리기(page.update)를 저장할 때 부르고 받은 id 를 같은 저장에 싣는다(알림은 저장 하나).
 */
function SettingsForm({ site, homeSlug, canUpload }: { site: Site; homeSlug: string; canUpload: boolean }) {
  const queries = useQueryClient();
  const inputs = { logo: useRef<HTMLInputElement>(null), favicon: useRef<HTMLInputElement>(null) };
  const [files, setFiles] = useState<Record<Photo, File | null>>({ logo: null, favicon: null });
  // 올린 파일과 받은 id — 저장이 422·재인증으로 돌아와 다시 보내도 같은 파일을 또 올리지 않는다(실패마다 media 행이 남지 않게)
  const uploaded = useRef<Partial<Record<Photo, { file: File; id?: string }>>>({});
  const saved = site.email_verification_required !== false;
  const form = useForm<SettingsValues>({
    resolver: zodResolver(settingsSchema),
    defaultValues: {
      name: site.name ?? "",
      email_verification_required: saved,
      signup_method: site.signup_method === "password" ? "password" : "link",
      signup_closed: site.signup_closed === true,
      business: Object.fromEntries(BUSINESS.map((f) => [f.key, site.business?.[f.key] ?? ""])) as Record<BusinessKey, string>,
      hidden_menus: site.hidden_menus ?? [],
      remove_logo: false,
      remove_favicon: false,
      kakao_map_key: site.kakao_map_key ?? "",
      home_page: homeSlug,
    },
  });
  const savedMenus = site.hidden_menus ?? [];
  const hidden = form.watch("hidden_menus");
  const required = form.watch("email_verification_required");
  const method = form.watch("signup_method");
  const save = useSave({
    // business 가 빠지면 서버는 그 칸을 그대로 둔다 — 저장된 값과 다를 때만 싣는다(사업자는 한 칸이라도 다르면 열 칸). 기본 설명은 A-211(SeoPage)로 옮겼다
    // 로고·파비콘은 파일을 골랐으면 올린 id, 빼기면 "", 아니면 싣지 않는다
    send: async ({ business, hidden_menus, remove_logo, remove_favicon, kakao_map_key, home_page, files, ...rest }: SettingsValues & { files: Record<Photo, File | null> }) => {
      const photos: Partial<Record<Photo, string>> = {};
      for (const [key, remove] of [["logo", remove_logo], ["favicon", remove_favicon]] as const) {
        const file = files[key];
        if (file && uploaded.current[key]?.file !== file) {
          // 몸통은 파일 바이트 그대로(생성 형은 string — binary). CSRF 헤더는 api 클라이언트가 붙인다
          const up = await api.POST("/api/admin/pages/media", { body: file as unknown as string, bodySerializer: (b) => b, headers: { "Content-Type": file.type } });
          if (!up.response.ok || !up.data) return up;
          uploaded.current[key] = { file, id: up.data.id };
        }
        if (file) photos[key] = uploaded.current[key]!.id;
        else if (remove) photos[key] = "";
      }
      return api.POST("/api/admin/settings", {
        body: {
          ...rest,
          ...(BUSINESS.some((f) => business[f.key] !== (site.business?.[f.key] ?? "")) ? { business } : {}),
          ...(hidden_menus.length !== savedMenus.length || hidden_menus.some((k) => !savedMenus.includes(k)) ? { hidden_menus } : {}),
          // 지도 키는 바꿨을 때만 — 실으면 작업 로그에 남는다
          ...(kakao_map_key.trim() !== (site.kakao_map_key ?? "") ? { kakao_map_key } : {}),
          // 홈 페이지는 바꿨을 때만 — 비우면 "" 로 지운다
          ...(home_page.trim() !== homeSlug ? { home_page: home_page.trim() } : {}),
          ...photos,
        },
      });
    },
    success: "사이트 설정을 저장했습니다",
    // 로고·파비콘 오류는 사진을 올린 뒤에만 난다(빼기는 늘 받는다) — 파일 칸이 있다
    focus: (field) => (field === "logo" || field === "favicon" ? inputs[field].current?.focus() : undefined),
    onSuccess: () => {
      setFiles({ logo: null, favicon: null });
      for (const input of Object.values(inputs)) if (input.current) input.current.value = "";
      form.resetField("remove_logo");
      form.resetField("remove_favicon");
      void queries.invalidateQueries({ queryKey: ["site"] });
      void queries.invalidateQueries({ queryKey: ["home"] });
    },
  });
  const error = form.formState.errors.name?.message ?? save.fieldErrors.name;
  const methodError = save.fieldErrors.signup_method;
  const menuError = save.fieldErrors.hidden_menus;
  const mapKeyError = save.fieldErrors.kakao_map_key;
  const homeError = save.fieldErrors.home_page;
  const menuChoices = ADMIN_SCREENS.filter((s) => s.menu && site.menu_choices?.includes(s.path));
  const verifyNotes = [
    required
      ? "켜면 가입한 사람은 메일로 주소를 확인해야 처음 로그인할 수 있습니다."
      : "꺼져 있으면 가입 폼에서 바로 비밀번호를 정하고, 이메일 주소가 그 사람의 것인지 확인하지 않습니다. 그동안 가입한 계정은 관리자 상세에 「이메일을 확인하지 않은 계정」으로 보입니다.",
    saved && !required && "끄면 이메일을 확인하지 않은 계정(확인을 기다리던 가입 포함)이 곧바로 로그인할 수 있습니다. 저장할 때 비밀번호를 다시 묻습니다.",
    !saved && required && "켜면 이메일을 확인하지 않은 계정은 로그아웃되고, 확인을 마칠 때까지 로그인할 수 없습니다.",
    // 경고일 뿐 저장은 막지 않는다(정확히 false 일 때만)
    required && site.mail_available === false && "메일 설정이 없어 지금은 회원가입을 받지 않습니다. 이메일을 확인하지 않은 계정은 메일을 설정할 때까지 로그인할 수 없습니다. 관리자 메뉴 「메일 설정」에서 설정하거나 이 칸을 끄세요.",
  ].filter(Boolean);
  // 경고는 저장된 값으로 계산한다(R-11). 저장은 막지 않는다
  const missing = site.type === "shop" ? missingRequired(site.business) : [];
  return (
    <form onSubmit={form.handleSubmit((v) => save.save({ ...v, files }))} noValidate className="max-w-lg space-y-4">
      <div className="space-y-1">
        <Label htmlFor="name">사이트 이름</Label>
        <Input id="name" aria-invalid={error ? true : undefined} aria-describedby={error ? "name-error" : undefined} {...form.register("name")} />
        {error && <p id="name-error" className="text-sm text-destructive">{error}</p>}
      </div>
      <PhotoField
        name="logo"
        label="로고"
        note="공개 화면 머리글의 홈 링크에 사이트 이름 대신 나오고, 사업자 정보의 상호가 있으면 검색엔진에 알리는 상호 정보에도 실립니다. 비우면 사이트 이름 글자입니다. JPEG·PNG"
        src={site.logo ?? ""}
        remove={form.register("remove_logo")}
        canUpload={canUpload}
        input={inputs.logo}
        onFile={(file) => setFiles((f) => ({ ...f, logo: file }))}
        error={save.fieldErrors.logo}
      />
      <PhotoField
        name="favicon"
        label="파비콘"
        note="브라우저 탭에 나오는 사이트 아이콘입니다. 비우면 브라우저 기본 아이콘입니다. 정사각형 JPEG·PNG"
        src={site.favicon ?? ""}
        remove={form.register("remove_favicon")}
        canUpload={canUpload}
        input={inputs.favicon}
        onFile={(file) => setFiles((f) => ({ ...f, favicon: file }))}
        error={save.fieldErrors.favicon}
      />
      <div className="space-y-1">
        <div className="flex items-center gap-2">
          <input id="email_verification_required" type="checkbox" aria-describedby="verify-note" {...form.register("email_verification_required")} />
          <Label htmlFor="email_verification_required">이메일 인증 필수</Label>
        </div>
        <div id="verify-note" className="space-y-1 text-sm text-muted-foreground">
          {verifyNotes.map((note) => <p key={String(note)}>{note}</p>)}
        </div>
      </div>
      <fieldset disabled={!required} aria-describedby={required ? "method-note" : undefined} className="space-y-1">
        <legend className="text-sm font-medium">가입 방식</legend>
        {METHODS.map((m) => (
          <div key={m.value} className="flex items-center gap-2">
            {/* register 를 쓰지 않는다 — 비활성 라디오는 값을 읽지 않아 저장 값이 비어 버린다 */}
            <input id={`method-${m.value}`} type="radio" name="signup_method" value={m.value} checked={method === m.value} onChange={() => form.setValue("signup_method", m.value)} />
            <Label htmlFor={`method-${m.value}`}>{m.label}</Label>
          </div>
        ))}
        {required && <p id="method-note" className="text-sm text-muted-foreground">{METHODS.find((m) => m.value === method)?.note}</p>}
        {methodError && <p className="text-sm text-destructive">{methodError}</p>}
      </fieldset>
      <div className="space-y-1">
        <div className="flex items-center gap-2">
          <input id="signup_closed" type="checkbox" aria-describedby="closed-note" {...form.register("signup_closed")} />
          <Label htmlFor="signup_closed">회원가입 받지 않음</Label>
        </div>
        <p id="closed-note" className="text-sm text-muted-foreground">켜면 가입 화면과 머리글·로그인 화면의 「회원가입」 링크가 사라집니다. 계정은 관리자가 「새 사용자」로 만듭니다.</p>
      </div>
      <fieldset className="space-y-2">
        <legend className="text-sm font-medium">사업자 정보</legend>
        {missing.length > 0 && <p className="text-sm font-medium">{`사업자 정보가 비어 있습니다: ${missing.join(", ")} — 전자상거래법 표시 의무 항목입니다`}</p>}
        <p className="text-sm text-muted-foreground">입력한 항목만 공개 화면 바닥글에 나옵니다</p>
        {BUSINESS.map((f) => {
          const id = `business-${f.key}`;
          const error = save.fieldErrors[`business.${f.key}`];
          return (
            <div key={f.key} className="space-y-1">
              <Label htmlFor={id}>{f.label}</Label>
              <Input id={id} autoComplete="off" aria-invalid={error ? true : undefined} aria-describedby={error ? `${id}-error` : undefined} {...form.register(`business.${f.key}`)} />
              {error && <p id={`${id}-error`} className="text-sm text-destructive">{error}</p>}
            </div>
          );
        })}
      </fieldset>
      {menuChoices.length > 0 && (
        <fieldset aria-describedby={menuError ? "menus-note menus-error" : "menus-note"} className="space-y-1">
          <legend className="text-sm font-medium">메뉴 숨김</legend>
          <p id="menus-note" className="text-sm text-muted-foreground">고른 메뉴는 모든 관리자의 메뉴에서 빠집니다. 화면은 주소로 그대로 열립니다. 대시보드·사이트 설정·역할·약관·결제 설정은 숨길 수 없습니다.</p>
          {menuChoices.map((s) => {
            const id = `hide-${s.path.replace("/", "-")}`;
            return (
              <div key={s.path} className="flex items-center gap-2">
                <input id={id} type="checkbox" checked={hidden.includes(s.path)} onChange={(e) => form.setValue("hidden_menus", e.target.checked ? [...hidden, s.path] : hidden.filter((k) => k !== s.path))} />
                <Label htmlFor={id}>{s.name}</Label>
              </div>
            );
          })}
          {menuError && <p id="menus-error" className="text-sm text-destructive">{menuError}</p>}
        </fieldset>
      )}
      <div className="space-y-1">
        <Label htmlFor="home_page">홈 페이지 주소</Label>
        <Input
          id="home_page"
          autoComplete="off"
          aria-invalid={homeError ? true : undefined}
          aria-describedby={homeError ? "home-page-note home-page-error" : "home-page-note"}
          {...form.register("home_page")}
        />
        <p id="home-page-note" className="text-sm text-muted-foreground">
          홈 맨 위에 보일 발행된 페이지의 주소(예: about)입니다. 비우면 소개 없이 사이트 이름만 나옵니다.
        </p>
        {homeError && <p id="home-page-error" className="text-sm text-destructive">{homeError}</p>}
      </div>
      <div className="space-y-1">
        <Label htmlFor="kakao_map_key">카카오맵 JavaScript 키</Label>
        <Input
          id="kakao_map_key"
          autoComplete="off"
          aria-invalid={mapKeyError ? true : undefined}
          aria-describedby={mapKeyError ? "map-key-note map-key-error" : "map-key-note"}
          {...form.register("kakao_map_key")}
        />
        <p id="map-key-note" className="text-sm text-muted-foreground">
          글·페이지 본문의 「지도 넣기」와 지도에 씁니다. 페이지에 실리는 공개 값이라 감추지 않습니다 — 카카오 개발자 콘솔의 JavaScript SDK 도메인에 이 사이트 주소를 등록해야 지도가 나옵니다. 비우면 지도 자리에 이름과 카카오맵 링크만 나옵니다.
        </p>
        {mapKeyError && <p id="map-key-error" className="text-sm text-destructive">{mapKeyError}</p>}
      </div>
      <ConfirmButton submit label="저장" title="사이트 설정을 저장할까요?" description="이메일 인증을 끄려면 비밀번호를 다시 확인합니다" save={save} />
    </form>
  );
}

type SiteType = "cms" | "shop";

const TYPES: readonly { value: SiteType; label: string }[] = [
  { value: "cms", label: "일반 사이트" },
  { value: "shop", label: "쇼핑몰" },
];

const WAIT = "사이트를 다시 띄우고 있습니다";

/**
 * 「사이트 유형」 카드(3-A1 스펙 5.1). 설정 폼과 다른 폼이고, 재인증은 서버가 물을 때 같은 대화상자에서 한다.
 * SPA 는 요청자가 최고 관리자인지 모른다 — 단추를 막지 않고 안내 한 줄과 서버 403 문구로 알린다(R-16).
 * 202 면 재기동을 기다려 새로 읽고, 204 는 낡은 화면이라 site 를 다시 읽는다(계획 해석 7). intervalMs·timeoutMs 는 시험용이다.
 */
export function SiteTypeCard({ type, intervalMs, timeoutMs }: { type: SiteType; intervalMs?: number; timeoutMs?: number }) {
  const queries = useQueryClient();
  const titleId = useId();
  const heading = useRef<HTMLHeadingElement>(null);
  const [choice, setChoice] = useState<SiteType>(type);
  const [target, setTarget] = useState<SiteType | null>(null);
  const poll = useTypePoll(target, { intervalMs, timeoutMs });
  const save = useSave<SiteType, number>({
    // 성공 문구는 하나이고 onSuccess 는 data 만 받는다 — 상태 코드를 data 로 싣는다
    send: async (value) => {
      const r = await api.POST("/api/admin/site-type", { body: { type: value } });
      return { ...r, data: r.response.status };
    },
    success: "사이트 유형 바꾸기를 요청했습니다",
    onSuccess: (status) => (status === 202 ? setTarget(choice) : void queries.invalidateQueries({ queryKey: ["site"] })),
  });
  // 대기로 바뀌면 단추가 사라진다 — 초점을 제목으로(WaitingScreen 과 같다)
  useEffect(() => {
    if (target) heading.current?.focus();
  }, [target]);
  const label = TYPES.find((t) => t.value === type)?.label;
  const description = [
    "사이트를 다시 띄웁니다. 몇 초 동안 사이트가 응답하지 않습니다.",
    "보내려고 넣어 둔 메일이 사라지고 로그인·가입 횟수 제한이 초기화됩니다.",
    type === "shop" && choice === "cms" && "쇼핑몰 화면과 메뉴가 사라집니다. 카테고리 등 데이터는 지우지 않습니다.",
  ].filter(Boolean).join(" ");
  return (
    <section aria-labelledby={titleId} className="mt-8 max-w-lg space-y-2">
      <h3 id={titleId} ref={heading} tabIndex={-1} className="text-lg font-semibold outline-none">사이트 유형</h3>
      {target ? (
        <>
          <p role="status">{poll.timedOut ? "오래 걸립니다. 그사이 다른 관리자가 유형을 바꿨을 수 있으니 새로 고쳐 지금 유형을 확인하세요. 계속 응답이 없으면 서버 로그를 확인하세요" : WAIT}</p>
          {poll.timedOut && (
            <Button
              type="button"
              onClick={() => {
                poll.retry();
                heading.current?.focus();
              }}
            >
              다시 시도
            </Button>
          )}
        </>
      ) : (
        <>
          <p>지금 유형: {label}</p>
          <p className="text-sm text-muted-foreground">사이트 유형은 「관리자」 역할만 바꿀 수 있습니다</p>
          <fieldset className="space-y-1">
            <legend className="sr-only">바꿀 유형</legend>
            {TYPES.map((t) => (
              <div key={t.value} className="flex items-center gap-2">
                <input
                  id={`site-type-${t.value}`}
                  type="radio"
                  name="site_type"
                  value={t.value}
                  checked={choice === t.value}
                  onChange={() => {
                    setChoice(t.value);
                    save.reset();
                  }}
                />
                <Label htmlFor={`site-type-${t.value}`}>{t.label}</Label>
              </div>
            ))}
          </fieldset>
          {choice === type ? (
            <Button type="button" disabled>유형 바꾸기</Button>
          ) : (
            <ConfirmButton ask label="유형 바꾸기" title="사이트 유형을 바꿀까요?" description={description} save={save} values={choice} />
          )}
        </>
      )}
    </section>
  );
}

/**
 * 유형 전환 뒤 재기동을 기다린다(3-A1 스펙 5.1). /api/site 의 type 이 target 이 되면 /admin/settings 를 새로 읽는다 — 관리자 chunk·쿼리 캐시를 버린다.
 * 연결 실패·5xx 는 「아직」이다. 시한이 지나도 계속 본다(useHealthPoll 과 같다). retry() 는 시간을 다시 재고 곧바로 한 번 읽는다.
 * 키는 ["site"] 아래가 아니다 — site 무효화·재시도와 섞이지 않게.
 */
export function useTypePoll(target: SiteType | null, { intervalMs = 1000, timeoutMs = 60_000 }: { intervalMs?: number; timeoutMs?: number } = {}) {
  const [round, setRound] = useState(0);
  const [timedOutRound, setTimedOutRound] = useState(-1);
  useEffect(() => {
    if (!target) return;
    const t = setTimeout(() => setTimedOutRound(round), timeoutMs);
    return () => clearTimeout(t);
  }, [target, round, timeoutMs]);
  const q = useQuery({
    queryKey: ["site-type", "poll"],
    enabled: target !== null,
    retry: false,
    gcTime: 0,
    refetchInterval: intervalMs,
    refetchIntervalInBackground: true,
    queryFn: async () => {
      const { data, response } = await api.GET("/api/site");
      if (!response.ok) throw new Error(`site ${response.status}`);
      return data?.type ?? null;
    },
  });
  const arrived = target !== null && q.data === target;
  useEffect(() => {
    if (arrived) window.location.assign("/admin/settings");
  }, [arrived]);
  return {
    timedOut: timedOutRound === round,
    retry: () => {
      setRound((r) => r + 1);
      void q.refetch();
    },
  };
}
