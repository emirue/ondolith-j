import { useQuery, useQueryClient } from "@tanstack/react-query";
import { useEffect, useRef, useState } from "react";
import { useForm } from "react-hook-form";
import { useParams } from "react-router";
import { useMe } from "@/features/auth/useMe";
import { api } from "@/shared/api/client";
import { LoadError, LoadFailure } from "@/shared/api/load";
import type { components } from "@/shared/api/schema";
import { SaveAlert, useSave } from "@/shared/api/useSave";
import { useFocusOnMount } from "@/shared/lib/useFocusOnMount";
import { Button } from "@/shared/ui/button";
import { Input } from "@/shared/ui/input";
import { Label } from "@/shared/ui/label";
import { PhotoField } from "./PhotoField";

type Screen = components["schemas"]["ScreenView"];

// 칸 검사는 서버가 한다(길이·줄바꿈·제어·방향 문자·링크 꼴·올린 사진). 여기는 안내만 — maxLength 는 조용히 잘라 쓰지 않는다
const NOTES: Record<string, string> = {
  text: "한 줄, 500자 이하",
  textarea: "5,000자 이하",
  url: "http·https 주소나 / 로 시작하는 사이트 안 경로, 500자 이하",
};

/**
 * 칸은 선언 순번으로 다룬다 — 칸 키를 폼 경로·객체 키로 쓰면 `constructor` 같은 키(키 규칙이 받는다)가 프로토타입 속성과 섞인다.
 * values[i] 는 글 칸의 값(사진 칸은 빈 자리), remove[i] 는 사진 칸의 빼기.
 */
type Values = { values: string[]; remove: boolean[] };

const saved = (s: Screen, key: string) => (s.values && Object.hasOwn(s.values, key) ? s.values[key]! : "");
const valuesOf = (s: Screen): Values => ({ values: (s.fields ?? []).map((f) => (f.type === "image" ? "" : saved(s, f.key ?? ""))), remove: (s.fields ?? []).map(() => false) });

/** /admin/theme-screens/:key — 활성 테마가 선언한 설정형 화면(A-212, 6-J2). 막는 것은 서버다(권한·선언). */
export function ThemeScreenPage() {
  const { key = "" } = useParams();
  // 같은 라우트에서 화면만 바뀌면 폼 값·저장 상태·고른 파일이 넘어가지 않게 다시 마운트한다(초점도 새 제목으로)
  return <ThemeScreen key={key} screenKey={key} />;
}

function ThemeScreen({ screenKey }: { screenKey: string }) {
  const heading = useFocusOnMount<HTMLHeadingElement>();
  const can = useMe().data?.can;
  // 409(폼을 연 뒤 테마가 바뀜) 횟수. 폼 key 에 넣어 늘 다시 마운트한다 — 다시 읽기가 실패해 선언이 그대로여도 앞 폼의 입력·실패가 남지 않게.
  // 안내는 폼 밖에 둔다 — 폼 안 SaveAlert 는 다시 마운트하면 사라진다. 다시 읽은 폼으로 저장하면 거둔다(staleShown)
  const [stale, setStale] = useState(0);
  const [staleShown, setStaleShown] = useState(false);
  const staleAlert = useRef<HTMLParagraphElement>(null);
  useEffect(() => {
    if (stale) staleAlert.current?.focus();
  }, [stale]);
  const screen = useQuery({
    // ["admin", "themes"] 아래 — 테마 켜기·올리기·지우기(ThemesPage)가 함께 다시 읽게 한다
    queryKey: ["admin", "themes", "screen", screenKey],
    // 떠나면 지운다 — 로그아웃 뒤 같은 탭의 다른 계정에게 앞 값이 보이지 않게(SeoPage 와 같다)
    gcTime: 0,
    // 고치는 동안 창 초점만으로 새 선언을 읽어 폼을 갈아 끼우지 않는다(PageEditPage 와 같다)
    refetchOnWindowFocus: false,
    queryFn: async () => {
      const { data, response } = await api.GET("/api/admin/theme-screens/{key}", { params: { path: { key: screenKey } } });
      if (!response.ok || !data) throw new LoadError(response.status);
      return data;
    },
  });
  return (
    <>
      <h2 ref={heading} tabIndex={-1} className="mb-4 text-xl font-semibold outline-none">{screen.data?.title ?? "테마 화면"}</h2>
      {staleShown && (
        <p ref={staleAlert} tabIndex={-1} role="alert" className="my-4 rounded-md border border-destructive p-3 text-sm text-destructive outline-none">
          테마가 바뀌었습니다. 새로 고침해 주세요
        </p>
      )}
      {screen.data ? (
        // 폼 값은 선언 순번이다 — 다시 읽은 선언(테마·칸 키·종류)이 다르면 다시 마운트해 값이 다른 칸 키로 나가지 않게 한다
        <ThemeScreenForm
          key={[stale, screen.data.theme_key, ...(screen.data.fields ?? []).map((f) => `${f.key}:${f.type}`)].join(" ")}
          screen={screen.data}
          canUpload={can?.["page.update"] === true}
          onStale={() => {
            setStale((n) => n + 1);
            setStaleShown(true);
            void screen.refetch();
          }}
          onSaved={() => setStaleShown(false)}
        />
      ) : (
        screen.isError && <LoadFailure error={screen.error} failed="테마 화면을 불러오지 못했습니다. 테마가 바뀌었으면 메뉴에서 다시 고르세요" />
      )}
    </>
  );
}

/**
 * 글 칸은 모두 보내고(빈 글자는 그 칸을 지운다), 사진 칸은 고른 파일이 있으면 A-310(/api/admin/pages/media, page.update)으로 올린 id, 빼기면 "", 아니면 보내지 않는다.
 * 사진 올리기는 SeoPage 와 같다 — 저장할 때 올리고, 422 뒤 다시 저장하면 같은 파일을 또 올리지 않는다. 화면 범위만 받은 역할은 page.update 가 없어 사진을 올릴 수 없다.
 * 폼을 연 테마 키(theme_key)를 함께 보낸다 — 그 사이 테마가 바뀌었으면 서버가 저장하지 않고 409 다(onStale: 부모가 알리고 다시 읽는다).
 */
function ThemeScreenForm({ screen, canUpload, onStale, onSaved }: { screen: Screen; canUpload: boolean; onStale: () => void; onSaved: () => void }) {
  const queries = useQueryClient();
  const fields = screen.fields ?? [];
  const inputs = useRef<(HTMLInputElement | null)[]>([]);
  const valuesError = useRef<HTMLParagraphElement>(null);
  const [files, setFiles] = useState<(File | null)[]>([]);
  const uploaded = useRef<({ file: File; id?: string } | undefined)[]>([]);
  const form = useForm<Values>({ defaultValues: valuesOf(screen) });
  const save = useSave({
    send: async ({ values, remove, files }: Values & { files: (File | null)[] }) => {
      const body: Record<string, string> = {};
      for (const [i, f] of fields.entries()) {
        const key = f.key ?? "";
        if (f.type !== "image") {
          body[key] = values[i] ?? "";
          continue;
        }
        const file = files[i];
        if (file && uploaded.current[i]?.file !== file) {
          // 몸통은 파일 바이트 그대로(생성 형은 string — binary). CSRF 헤더는 api 클라이언트가 붙인다
          const up = await api.POST("/api/admin/pages/media", { body: file as unknown as string, bodySerializer: (b) => b, headers: { "Content-Type": file.type } });
          if (!up.response.ok || !up.data) return up;
          uploaded.current[i] = { file, id: up.data.id };
        }
        if (file) body[key] = uploaded.current[i]?.id ?? "";
        else if (remove[i]) body[key] = "";
      }
      const saved = await api.POST("/api/admin/theme-screens/{key}", { params: { path: { key: screen.key ?? "" } }, body: { theme_key: screen.theme_key, values: body } });
      if (saved.response.status === 409) onStale();
      return saved;
    },
    success: "테마 화면을 저장했습니다",
    // 오류 키는 values.<칸 키>(칸 차례) 또는 values(선언에 없는 칸 — 테마가 바뀐 뒤의 낡은 폼)
    focus: (field) => {
      const i = fields.findIndex((f) => `values.${f.key}` === field);
      if (i < 0) valuesError.current?.focus();
      else if (fields[i]!.type === "image") (inputs.current[i] ?? document.getElementById(`ts-${fields[i]!.key}-remove`))?.focus();
      else form.setFocus(`values.${i}`);
    },
    onSuccess: async () => {
      onSaved();
      setFiles([]);
      for (const input of inputs.current) if (input) input.value = "";
      // 서버가 정리한 값(앞뒤 공백)과 새 사진으로 다시 채운다
      await queries.invalidateQueries({ queryKey: ["admin", "themes", "screen", screen.key] });
      form.reset(valuesOf(queries.getQueryData<Screen>(["admin", "themes", "screen", screen.key]) ?? screen));
    },
  });
  const err = save.fieldErrors;
  // 칸 id 는 ts-<칸 키> 다. 고정 id 는 그 접두 밖에 둔다 — 칸 키 public 이 안내 문단 id 와 겹치지 않게
  return (
    <form aria-label={screen.title} aria-describedby="theme-screen-public" onSubmit={form.handleSubmit((v) => save.save({ ...v, files }))} noValidate className="max-w-lg space-y-4">
      <p id="theme-screen-public" className="text-sm text-muted-foreground">이 화면에 넣은 값은 누구나 읽을 수 있는 공개 값입니다(/api/theme-screens). 사이트가 공개 화면에 보이는 데 씁니다. 개인정보나 비밀을 넣지 마세요.</p>
      <SaveAlert failure={save.failure} />
      {err.values && (
        <p ref={valuesError} tabIndex={-1} className="text-sm text-destructive outline-none">
          {`${err.values} — 테마가 바뀌었을 수 있습니다. 화면을 다시 여세요`}
        </p>
      )}
      {fields.map((f, i) => {
        const id = `ts-${f.key}`;
        const error = err[`values.${f.key}`];
        if (f.type === "image") {
          const photo = saved(screen, f.key ?? "");
          return (
            <PhotoField
              key={id}
              name={id}
              label={f.label ?? ""}
              note="JPEG·PNG. 사진 주소도 공개 값으로 나갑니다"
              src={photo ? `/api/media/${photo}` : ""}
              remove={form.register(`remove.${i}`)}
              canUpload={canUpload}
              input={(el) => {
                inputs.current[i] = el;
              }}
              onFile={(file) => setFiles((now) => Object.assign([...now], { [i]: file }))}
              error={error}
            />
          );
        }
        const described = [`${id}-note`, error && `${id}-error`].filter(Boolean).join(" ");
        return (
          <div key={id} className="space-y-1">
            <Label htmlFor={id}>{f.label}</Label>
            {f.type === "textarea" ? (
              <textarea id={id} rows={6} className="w-full rounded-md border border-input bg-background p-2 text-sm" aria-invalid={error ? true : undefined} aria-describedby={described} {...form.register(`values.${i}`)} />
            ) : (
              // url 도 글 칸이다 — type="url" 은 사이트 안 경로(/about)를 틀린 값으로 본다
              <Input id={id} autoComplete="off" inputMode={f.type === "url" ? "url" : undefined} aria-invalid={error ? true : undefined} aria-describedby={described} {...form.register(`values.${i}`)} />
            )}
            <p id={`${id}-note`} className="text-sm text-muted-foreground">{NOTES[f.type ?? ""]}</p>
            {error && <p id={`${id}-error`} className="text-sm text-destructive">{error}</p>}
          </div>
        );
      })}
      <Button type="submit" aria-disabled={save.pending || undefined} className="aria-disabled:opacity-50">
        {save.pending ? "처리 중…" : "저장"}
      </Button>
    </form>
  );
}
