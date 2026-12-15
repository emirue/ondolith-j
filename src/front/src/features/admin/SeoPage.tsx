import { zodResolver } from "@hookform/resolvers/zod";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { useRef, useState } from "react";
import { type FieldPath, useForm } from "react-hook-form";
import { z } from "zod";
import { useMe } from "@/features/auth/useMe";
import { api } from "@/shared/api/client";
import { LoadError, LoadFailure } from "@/shared/api/load";
import type { components } from "@/shared/api/schema";
import { SaveAlert, useSave } from "@/shared/api/useSave";
import { useFocusOnMount } from "@/shared/lib/useFocusOnMount";
import { Button } from "@/shared/ui/button";
import { Input } from "@/shared/ui/input";
import { Label } from "@/shared/ui/label";

type Seo = components["schemas"]["SeoView"];

// 칸 검사는 서버가 한다(300자·제어 문자·값 모양·robots 줄). 422 의 errors.<칸> 이 칸 옆에 보인다
const seoSchema = z.object({
  description: z.string(),
  noindex: z.boolean(),
  google_verification: z.string(),
  naver_verification: z.string(),
  bing_verification: z.string(),
  robots_extra: z.string(),
  remove_image: z.boolean(),
});

type SeoValues = z.infer<typeof seoSchema>;

const VERIFY = [
  { key: "google_verification", label: "구글 소유 확인" },
  { key: "naver_verification", label: "네이버 소유 확인" },
  { key: "bing_verification", label: "빙 소유 확인" },
] as const;

/** /admin/seo — 검색 노출(A-211, 6-B). 값은 모두 공개 문서·robots.txt 에 실리는 공개 값이다. 권한이 없으면 폼 대신 안내, 막는 것은 서버다. */
export function SeoPage() {
  const heading = useFocusOnMount<HTMLHeadingElement>();
  const me = useMe();
  const can = me.data?.can;
  const seo = useQuery({
    queryKey: ["admin", "seo"],
    enabled: can?.["settings.update"] === true,
    // 떠나면 지운다 — 로그아웃 뒤 같은 탭의 다른 계정에게 앞 값이 보이지 않게(MailPage 와 같다)
    gcTime: 0,
    queryFn: async () => {
      const { data, response } = await api.GET("/api/admin/seo");
      if (!response.ok || !data) throw new LoadError(response.status);
      return data;
    },
  });
  return (
    <>
      <h2 ref={heading} tabIndex={-1} className="mb-4 text-xl font-semibold outline-none">검색 노출</h2>
      {me.isPending ? null : me.isError ? (
        <p role="alert">검색 노출 설정을 불러오지 못했습니다</p>
      ) : can?.["settings.update"] !== true ? (
        <p>권한이 없습니다</p>
      ) : seo.data ? (
        // 처음 값이 온 뒤에 폼을 그린다(defaultValues 는 첫 그리기 값만 쓴다)
        <SeoForm seo={seo.data} canUpload={can["page.update"] === true} />
      ) : (
        seo.isError && <LoadFailure error={seo.error} failed="검색 노출 설정을 불러오지 못했습니다" />
      )}
    </>
  );
}

const valuesOf = (seo: Seo): SeoValues => ({
  description: seo.description ?? "",
  noindex: seo.noindex === true,
  google_verification: seo.google_verification ?? "",
  naver_verification: seo.naver_verification ?? "",
  bing_verification: seo.bing_verification ?? "",
  robots_extra: seo.robots_extra ?? "",
  remove_image: false,
});

/**
 * 대표 이미지는 A-310 사진 올리기(/api/admin/pages/media, page.update)를 그대로 쓴다 — 고른 파일은 기존 사진 처리(jpg·png 재인코딩)를 거친다. 고른 파일은 저장할 때
 * 올리고, 받은 id 를 같은 저장에 싣는다(알림은 저장 하나). 올리기가 실패하면 저장하지 않고 그 실패를 그린다.
 */
function SeoForm({ seo, canUpload }: { seo: Seo; canUpload: boolean }) {
  const queries = useQueryClient();
  const fileInput = useRef<HTMLInputElement>(null);
  const [file, setFile] = useState<File | null>(null);
  // 올린 파일과 받은 id — 저장이 422 로 돌아온 뒤 다시 저장해도 같은 파일을 또 올리지 않는다(실패마다 media 행이 남지 않게)
  const uploaded = useRef<{ file: File; id?: string } | null>(null);
  const image = seo.og_image ?? "";
  const form = useForm<SeoValues>({ resolver: zodResolver(seoSchema), defaultValues: valuesOf(seo) });
  const save = useSave({
    send: async ({ remove_image, file, ...values }: SeoValues & { file: File | null }) => {
      let og_image = remove_image ? "" : undefined;
      if (file && uploaded.current?.file !== file) {
        // 몸통은 파일 바이트 그대로(생성 형은 string — binary). CSRF 헤더는 api 클라이언트가 붙인다
        const up = await api.POST("/api/admin/pages/media", { body: file as unknown as string, bodySerializer: (b) => b, headers: { "Content-Type": file.type } });
        if (!up.response.ok || !up.data) return up;
        uploaded.current = { file, id: up.data.id };
      }
      if (file) og_image = uploaded.current!.id;
      return api.POST("/api/admin/seo", { body: { ...values, ...(og_image === undefined ? {} : { og_image }) } });
    },
    success: "검색 노출 설정을 저장했습니다",
    // og_image 오류는 사진을 올린 뒤에만 난다(빼기는 늘 받는다) — 파일 칸이 있다
    focus: (field) => (field === "og_image" ? fileInput.current?.focus() : form.setFocus(field as FieldPath<SeoValues>)),
    onSuccess: async () => {
      setFile(null);
      if (fileInput.current) fileInput.current.value = "";
      // 기본 설명은 /api/site 에도 있다
      queries.invalidateQueries({ queryKey: ["site"] });
      // 서버가 정리한 값(태그에서 뽑은 소유 확인 값·공백을 걷은 robots 줄)을 칸에 다시 채운다(ProductVariants 와 같다)
      await queries.invalidateQueries({ queryKey: ["admin", "seo"] });
      form.reset(valuesOf(queries.getQueryData<Seo>(["admin", "seo"]) ?? seo));
    },
  });
  const err = save.fieldErrors;
  const described = (id: string, note?: string) => [note, err[id] && `${id}-error`].filter(Boolean).join(" ") || undefined;
  const message = (id: string) => err[id] && <p id={`${id}-error`} className="text-sm text-destructive">{err[id]}</p>;
  return (
    <form onSubmit={form.handleSubmit((v) => save.save({ ...v, file }))} noValidate className="max-w-lg space-y-4">
      <SaveAlert failure={save.failure} />
      <div className="space-y-1">
        <Label htmlFor="description">기본 설명</Label>
        <Input id="description" autoComplete="off" aria-invalid={err.description ? true : undefined} aria-describedby={described("description", "description-note")} {...form.register("description")} />
        <p id="description-note" className="text-sm text-muted-foreground">검색 결과와 링크 미리보기에 나오는 사이트 설명입니다. 홈·게시판·상품 목록처럼 자기 설명이 없는 화면에 쓰입니다. 300자 이하</p>
        {message("description")}
      </div>
      <div className="space-y-1">
        <div className="flex items-center gap-2">
          <input id="noindex" type="checkbox" aria-describedby="noindex-note" {...form.register("noindex")} />
          <Label htmlFor="noindex">검색 노출 끄기</Label>
        </div>
        <p id="noindex-note" className="text-sm text-muted-foreground">켜면 모든 공개 화면이 검색엔진에 「색인하지 말라」(noindex)고 알립니다. robots.txt 로 막지는 않습니다 — 막으면 검색엔진이 이 알림을 읽지 못합니다.</p>
      </div>
      <fieldset className="space-y-2" aria-describedby="verify-note">
        <legend className="text-sm font-medium">소유 확인</legend>
        <p id="verify-note" className="text-sm text-muted-foreground">각 검색엔진 도구가 준 태그를 그대로 붙여 넣으면 값만 저장합니다. 홈 화면에 실립니다. 비우면 뺍니다.</p>
        {VERIFY.map((v) => (
          <div key={v.key} className="space-y-1">
            <Label htmlFor={v.key}>{v.label}</Label>
            <Input id={v.key} autoComplete="off" aria-invalid={err[v.key] ? true : undefined} aria-describedby={described(v.key)} {...form.register(v.key)} />
            {message(v.key)}
          </div>
        ))}
      </fieldset>
      <div className="space-y-1">
        <Label htmlFor="robots_extra">robots.txt 추가 규칙</Label>
        <textarea id="robots_extra" rows={6} spellCheck={false} className="w-full rounded-md border border-input bg-background p-2 font-mono text-sm" aria-invalid={err.robots_extra ? true : undefined} aria-describedby={described("robots_extra", "robots-note")} {...form.register("robots_extra")} />
        <p id="robots-note" className="text-sm text-muted-foreground">기본 규칙 뒤에 붙습니다. User-agent·Disallow·Crawl-delay·Sitemap(이 사이트 주소) 줄과 # 주석만 적을 수 있습니다. 기본 규칙(관리자·내 정보·검색 막기)을 덮지 않게 Allow 는 받지 않습니다. 2000자 이하</p>
        {message("robots_extra")}
      </div>
      <fieldset className="space-y-2" aria-describedby={described("og_image", "image-note")}>
        <legend className="text-sm font-medium">대표 이미지</legend>
        <p id="image-note" className="text-sm text-muted-foreground">링크 미리보기에 쓰는 사진입니다. 글·상품처럼 자기 사진이 있는 화면은 자기 사진이 먼저입니다. JPEG·PNG</p>
        {image && (
          <>
            <img src={`/api/media/${image}`} alt="지금 대표 이미지" className="max-h-40 rounded-md border" />
            <div className="flex items-center gap-2">
              <input id="remove_image" type="checkbox" {...form.register("remove_image")} />
              <Label htmlFor="remove_image">대표 이미지 빼기</Label>
            </div>
          </>
        )}
        {canUpload ? (
          <div className="space-y-1">
            <Label htmlFor="image_file">{image ? "새 대표 이미지" : "대표 이미지 파일"}</Label>
            <input id="image_file" ref={fileInput} type="file" accept="image/jpeg,image/png" onChange={(e) => setFile(e.target.files?.[0] ?? null)} />
          </div>
        ) : (
          <p className="text-sm">사진을 올리려면 페이지 편집 권한(page.update)이 있어야 합니다</p>
        )}
        {message("og_image")}
      </fieldset>
      <Button type="submit" aria-disabled={save.pending || undefined} className="aria-disabled:opacity-50">
        {save.pending ? "처리 중…" : "저장"}
      </Button>
    </form>
  );
}
