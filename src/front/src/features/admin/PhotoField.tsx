import type { Ref } from "react";
import type { UseFormRegisterReturn } from "react-hook-form";
import { Label } from "@/shared/ui/label";

/**
 * 사진 칸 하나(6-B 대표 이미지, 6-I 로고·파비콘): 지금 사진 미리보기와 빼기, 파일 고르기(jpg·png), 오류. 올리기는 하지 않는다 — 고른 파일은 화면의 useSave 가
 * 저장할 때 A-310 으로 올린다(관리 변경 요청은 useSave 안에서 나간다 — adminContract). name 은 422 errors 의 키이고 요소 id 의 앞이다.
 */
export function PhotoField({ name, label, note, src, remove, canUpload, input, onFile, error }: {
  name: string;
  label: string;
  note: string;
  /** 지금 사진 주소. 없으면 "" */
  src: string;
  remove: UseFormRegisterReturn;
  canUpload: boolean;
  input: Ref<HTMLInputElement>;
  onFile: (file: File | null) => void;
  error?: string;
}) {
  return (
    <fieldset className="min-w-0 space-y-2" aria-describedby={[`${name}-note`, error && `${name}-error`].filter(Boolean).join(" ")}>
      <legend className="text-sm font-medium">{label}</legend>
      <p id={`${name}-note`} className="text-sm text-muted-foreground">{note}</p>
      {src && (
        <>
          <img src={src} alt={`지금 ${label}`} className="max-h-40 rounded-md border" />
          <div className="flex items-center gap-2">
            <input id={`${name}-remove`} type="checkbox" {...remove} />
            <Label htmlFor={`${name}-remove`}>{`${label} 빼기`}</Label>
          </div>
        </>
      )}
      {canUpload ? (
        <div className="space-y-1">
          <Label htmlFor={`${name}-file`}>{src ? `새 ${label}` : `${label} 파일`}</Label>
          <input id={`${name}-file`} ref={input} type="file" className="block w-full min-w-0 text-sm" accept="image/jpeg,image/png" onChange={(e) => onFile(e.target.files?.[0] ?? null)} />
        </div>
      ) : (
        <p className="text-sm">사진을 올리려면 페이지 편집 권한(page.update)이 있어야 합니다</p>
      )}
      {error && <p id={`${name}-error`} className="text-sm text-destructive">{error}</p>}
    </fieldset>
  );
}
