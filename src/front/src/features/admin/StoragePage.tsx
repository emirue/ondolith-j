import { useQuery, useQueryClient } from "@tanstack/react-query";
import { Fragment, type InputHTMLAttributes } from "react";
import { useForm, type FieldPath } from "react-hook-form";
import { api } from "@/shared/api/client";
import { LoadError, LoadFailure } from "@/shared/api/load";
import type { components } from "@/shared/api/schema";
import { useSave } from "@/shared/api/useSave";
import { useFocusOnMount } from "@/shared/lib/useFocusOnMount";
import { ConfirmButton } from "@/shared/ui/confirm";
import { Input } from "@/shared/ui/input";
import { Label } from "@/shared/ui/label";

type StorageView = components["schemas"]["StorageView"];
type StorageValues = components["schemas"]["StorageInput"] & { backend: "local" | "s3"; secret_key: string; path_style: boolean };
type MigrateResult = components["schemas"]["MigrateResult"];

const KEY = ["admin", "storage"];
const BACKENDS: Record<string, string> = { local: "로컬(서버의 업로드 폴더)", s3: "S3 호환 버킷" };
const UNREADABLE = "저장된 시크릿 키를 열 수 없습니다. 다시 입력하세요";
const MANAGER_ONLY = "파일 저장소 설정은 최고 관리자만 바꿀 수 있습니다";

/**
 * /admin/storage — 파일 저장소(A-210, 6-F2). 저장·연결 확인은 superuser 만(can_manage), 메뉴는 settings.update 면 보인다.
 * 연결 확인은 지금 칸의 값으로(빈 시크릿 칸은 저장된 값) 시험 파일을 쓰고 읽고 지운다. S3 로 저장하면 서버가 그 확인을 지난 뒤에만 저장한다.
 * 옮기기(6-F3)는 서버가 업로드 폴더를 걸어 버킷으로 보낸다 — 화면은 아무 값도 보내지 않는다.
 */
export function StoragePage() {
  const heading = useFocusOnMount<HTMLHeadingElement>();
  const storage = useQuery({
    queryKey: KEY,
    // 떠나면 지운다 — 로그아웃 뒤 같은 탭의 다른 계정에게 앞 값이 응답 전에 보이지 않게
    gcTime: 0,
    queryFn: async () => {
      const { data, response } = await api.GET("/api/admin/storage");
      if (!response.ok || !data) throw new LoadError(response.status);
      return data;
    },
  });
  const view = storage.data;
  return (
    <>
      <h2 ref={heading} tabIndex={-1} className="mb-4 text-xl font-semibold outline-none">파일 저장소</h2>
      <div role="note" className="mb-4 max-w-lg space-y-1 rounded-md border p-3 text-sm">
        <p>사진·첨부를 어디에 둘지 고릅니다. 파일은 언제나 이 서버가 같은 주소로, 같은 권한 검사를 거쳐 내려줍니다 — 버킷이 비공개여도 됩니다(공개로 두지 마세요).</p>
        <p>바꾸기 전에 올린 파일은 그 자리에 남아 계속 보입니다. 저장 위치를 로컬로 되돌려도 자격증명이 있는 동안은 버킷의 파일이 보입니다.</p>
        <p>버킷에 둔 파일은 백업 파일에 들어가지 않습니다 — 버킷의 버전 관리를 켜 두세요.</p>
      </div>
      {storage.isError && <LoadFailure error={storage.error} failed="파일 저장소 설정을 불러오지 못했습니다" />}
      {view && (
        <div className="max-w-lg min-w-0 space-y-4">
          {view.secret_key_unreadable && <p id="storage-state">{UNREADABLE}</p>}
          {view.can_manage ? (
            <>
              <StorageForm view={view} />
              <StorageMigrate />
            </>
          ) : (
            <StorageReadOnly view={view} />
          )}
        </div>
      )}
    </>
  );
}

function StorageReadOnly({ view }: { view: StorageView }) {
  const rows: [string, string][] = [
    ["저장 위치", view.backend === "s3" ? "S3 호환 버킷" : "로컬"],
    ["엔드포인트", view.endpoint || "AWS S3 (리전으로 정해짐)"],
    ["리전", view.region || "없음"],
    ["버킷", view.bucket || "없음"],
    ["액세스 키", view.access_key || "없음"],
    ["시크릿 키", view.secret_key_set ? "설정됨" : "설정되지 않음"],
    ["경로 방식 주소", view.path_style ? "예" : "아니오"],
  ];
  return (
    <>
      <dl aria-label="저장된 값" className="grid grid-cols-[auto_minmax(0,1fr)] gap-x-4 gap-y-1">
        {rows.map(([name, value]) => (
          <Fragment key={name}>
            <dt className="font-medium">{name}</dt>
            <dd className="[overflow-wrap:anywhere]">{value}</dd>
          </Fragment>
        ))}
      </dl>
      <p>{MANAGER_ONLY}</p>
    </>
  );
}

/** 데이터가 온 뒤에 마운트한다 — defaultValues 는 첫 그리기 값만 쓴다. 시크릿 칸은 GET 값으로 채우지 않는다(늘 빈 값). */
function StorageForm({ view }: { view: StorageView }) {
  const queries = useQueryClient();
  const form = useForm<StorageValues>({
    defaultValues: {
      backend: view.backend === "s3" ? "s3" : "local",
      endpoint: view.endpoint ?? "",
      region: view.region ?? "",
      bucket: view.bucket ?? "",
      access_key: view.access_key ?? "",
      secret_key: "",
      path_style: view.path_style ?? false,
    },
  });
  const focus = (name: string) => form.setFocus(name as FieldPath<StorageValues>);
  // useSave 는 useMutation 을 쓰지 않는다 — 시크릿이 변경 캐시에 남지 않는다. 단추 하나에 useSave 하나 — 한쪽을 보내면 다른 쪽의 지난 실패·칸 오류를 지운다
  const save = useSave<StorageValues>({
    send: (body) => {
      verify.reset();
      return api.POST("/api/admin/storage", { body });
    },
    success: "파일 저장소 설정을 저장했습니다",
    offline: "서버에 연결하지 못했습니다",
    onSuccess: () => {
      form.setValue("secret_key", "");
      queries.invalidateQueries({ queryKey: KEY });
    },
    focus,
  });
  const verify = useSave<StorageValues>({
    send: (body) => {
      save.reset();
      return api.POST("/api/admin/storage/verify", { body });
    },
    success: "저장소에 시험 파일을 쓰고, 읽고, 지웠습니다. 이 값으로 저장할 수 있습니다.",
    offline: "서버에 연결하지 못했습니다",
    focus,
  });
  // 연결 확인은 폼 제출이 아니라 지금 칸의 값으로 보낸다
  const values = form.watch();
  const field = (name: Exclude<FieldPath<StorageValues>, "backend" | "path_style">, label: string, o: { hint?: string; extra?: string } & InputHTMLAttributes<HTMLInputElement> = {}) => {
    const { hint, extra, ...input } = o;
    const error = save.fieldErrors[name] ?? verify.fieldErrors[name];
    const ids = [hint && `${name}-hint`, extra, error && `${name}-error`].filter(Boolean).join(" ");
    return (
      <div className="min-w-0 space-y-1">
        <Label htmlFor={name}>{label}</Label>
        <Input id={name} autoComplete="off" className="w-full min-w-0" aria-invalid={error ? true : undefined} aria-describedby={ids || undefined} {...input} {...form.register(name)} />
        {hint && <p id={`${name}-hint`} className="text-sm text-muted-foreground">{hint}</p>}
        {error && <p id={`${name}-error`} className="text-sm text-destructive">{error}</p>}
      </div>
    );
  };
  const backendError = save.fieldErrors.backend ?? verify.fieldErrors.backend;
  return (
    <form onSubmit={form.handleSubmit(save.save)} noValidate className="min-w-0 space-y-4">
      <fieldset className="min-w-0 space-y-4">
        <legend className="sr-only">파일 저장소 설정</legend>
        <div className="space-y-1">
          <Label htmlFor="backend">저장 위치</Label>
          <select
            id="backend"
            autoComplete="off"
            className="h-8 w-full min-w-0 rounded-lg border border-input bg-transparent px-2.5 text-base md:text-sm"
            aria-invalid={backendError ? true : undefined}
            aria-describedby={["backend-hint", backendError && "backend-error"].filter(Boolean).join(" ")}
            {...form.register("backend")}
          >
            {Object.entries(BACKENDS).map(([value, name]) => <option key={value} value={value}>{name}</option>)}
          </select>
          <p id="backend-hint" className="text-sm text-muted-foreground">새로 올리는 파일이 이곳에 갑니다. S3 로 저장하면 먼저 연결을 확인하고, 실패하면 저장하지 않습니다.</p>
          {backendError && <p id="backend-error" className="text-sm text-destructive">{backendError}</p>}
        </div>
        {field("endpoint", "엔드포인트", { type: "url", hint: "비우면 AWS S3(리전으로 주소가 정해집니다). R2·MinIO 등은 http(s)://호스트[:포트] — 경로 없이." })}
        {field("region", "리전", { hint: "R2 는 auto, MinIO 는 대개 us-east-1" })}
        {field("bucket", "버킷")}
        {field("access_key", "액세스 키")}
        {field("secret_key", "시크릿 키", {
          type: "password",
          autoComplete: "new-password",
          hint: "비워 두면 저장된 시크릿 키를 그대로 둡니다. 저장된 시크릿 키는 다시 보이지 않습니다.",
          extra: view.secret_key_unreadable ? "storage-state" : undefined,
        })}
        <div className="space-y-1">
          <div className="flex items-center gap-2">
            <input id="path_style" type="checkbox" className="size-4" aria-describedby="path_style-hint" {...form.register("path_style")} />
            <Label htmlFor="path_style">경로 방식 주소</Label>
          </div>
          <p id="path_style-hint" className="text-sm text-muted-foreground">버킷을 호스트 이름이 아니라 주소의 경로에 넣습니다(MinIO 등).</p>
        </div>
      </fieldset>
      <div className="flex flex-wrap gap-2">
        <ConfirmButton label="연결 확인" title="연결을 확인할까요?" description="관리자 비밀번호를 다시 확인한 뒤 시험 파일을 쓰고, 읽고, 지웁니다" save={verify} values={values} />
        <ConfirmButton submit label="저장" title="파일 저장소 설정을 저장할까요?" description="관리자 비밀번호를 다시 확인한 뒤 저장합니다" save={save} />
      </div>
    </form>
  );
}

function StorageMigrate() {
  const migrate = useSave<void, MigrateResult>({
    send: () => api.POST("/api/admin/storage/migrate"),
    success: (r) => {
      const moved = r?.moved ?? 0;
      const left = r?.left ?? 0;
      if (moved === 0 && left === 0) return "옮길 로컬 파일이 없습니다.";
      return `${moved}개를 버킷으로 옮겼습니다.` + (left > 0 ? ` ${left}개가 남았습니다 — 한 번에 40초까지 옮깁니다. 다시 누르세요.` : "");
    },
    // 읽지 못한 폴더 500 은 옮긴 수와 고칠 일을 싣는다 — 「저장하지 못했습니다」로 덮으면 다 옮긴 줄 안다
    detailed: [500],
    offline: "서버에 연결하지 못했습니다",
  });
  return (
    <section aria-labelledby="migrate-heading" className="min-w-0 space-y-2 border-t pt-4">
      <h3 id="migrate-heading" className="font-semibold">로컬 파일 옮기기</h3>
      <p className="text-sm text-muted-foreground">
        S3 로 바꾸기 전에 올린 파일은 서버 디스크에 남아 있고, 그대로 보입니다. 옮기기를 누르면 버킷으로 보낸 뒤 서버의 사본을 지웁니다. 한 번에 40초씩 옮기고, 남으면 남은 개수를 알려 드립니다. 옮기는 중에는 버킷 설정을 바꾸지 마세요.
      </p>
      <ConfirmButton ask label="버킷으로 옮기기" title="서버의 파일을 버킷으로 보내고 서버의 사본을 지울까요?" description="관리자 비밀번호를 다시 확인한 뒤 옮깁니다. 1분 가까이 걸릴 수 있습니다" save={migrate} values={undefined} />
    </section>
  );
}
