import { useQueryClient } from "@tanstack/react-query";
import { useState } from "react";
import { useMe } from "@/features/auth/useMe";
import { api } from "@/shared/api/client";
import type { components } from "@/shared/api/schema";
import { useSave } from "@/shared/api/useSave";
import { ConfirmButton } from "@/shared/ui/confirm";
import { Label } from "@/shared/ui/label";
import { useNotice } from "@/shared/ui/notice";

type ProductDetail = components["schemas"]["ProductDetail"];

/** 서버 ProductImagesController.MAX_IMAGES 와 같은 값·문구 */
const MAX_IMAGES = 10;
const FULL = "사진은 상품마다 10장까지입니다";
// 413 은 요청 크기 필터의 문구가 섞여 화면 문구로 바꾼다(RichEditor 와 같다)
const TOO_BIG = "사진이 너무 큽니다 (한 장에 10MB 까지)";
const UPLOAD_FAILED = "사진을 올리지 못했습니다. 다시 시도하세요";
// 끌어다 놓은 파일은 accept 가 거르지 않아 화면이 거른다 — 서버 415 문구·요청 크기 필터의 사진 한도(10 MiB)와 같다
const NOT_IMAGE = "jpg·png 사진만 올릴 수 있습니다";
const IMAGE_TYPES = ["image/jpeg", "image/png"];
const MAX_BYTES = 10 * 1024 * 1024;

/**
 * 사진 칸(A-503). 첫 장이 대표다. 고른 파일을 차례로 하나씩 보낸다 — 서버의 처리 자리가 하나다(1-C3).
 * 한 장이 거절되면 파일 이름과 서버 문구를 모아 보이고 다음 장으로 간다. 끝나면 상세를 다시 읽는다.
 * 올리기는 useSave 를 쓰지 않는다 — 한 번에 여러 요청이고 실패가 장마다다. 그래서 올린 장 수를 직접 알린다(FR-724, 6-A — 모두 실패면 알리지 않는다).
 * 지우기는 사진마다 확인 단추와 useSave 하나다. 올리기 칸에 파일을 끌어다 놓아도 된다(FR-721, 6-A) — 받을 수 없는 파일은 보내지 않고 이름과 이유를 함께 보인다.
 */
export function ProductImages({ product }: { product: ProductDetail }) {
  const queries = useQueryClient();
  const notice = useNotice();
  const manage = useMe().data?.can?.["product.manage"] === true;
  const [progress, setProgress] = useState<string | null>(null);
  const [failures, setFailures] = useState<string[]>([]);
  const id = product.id ?? "";
  const images = product.images ?? [];
  const full = images.length >= MAX_IMAGES;
  const reread = () => queries.invalidateQueries({ queryKey: ["admin", "shop", "product", product.id] });

  const upload = async (files: File[], refused: string[] = []) => {
    notice.clear();
    setFailures(refused);
    if (!files.length) return;
    const failed: string[] = [];
    for (const [i, file] of files.entries()) {
      // 고르면 곧바로 올려 칸에 머물지 않는다 — 올리는 파일 이름을 여기 보인다(FR-721)
      setProgress(`사진 ${i + 1}/${files.length} 올리는 중 (${file.name})`);
      try {
        // 몸통은 파일 바이트 그대로(생성 형은 string — binary). CSRF 헤더는 api 클라이언트가 붙인다
        const { response, error } = await api.POST("/api/admin/shop/products/{id}/images", {
          params: { path: { id } },
          body: file as unknown as string,
          bodySerializer: (b) => b,
          headers: { "Content-Type": file.type },
        });
        // 서버 detail 은 코드 상수 문구다
        const detail = (error as { detail?: unknown } | undefined)?.detail;
        if (!response.ok) failed.push(`${file.name}: ${response.status === 413 ? TOO_BIG : typeof detail === "string" && detail ? detail : UPLOAD_FAILED}`);
      } catch {
        failed.push(`${file.name}: ${UPLOAD_FAILED}`);
      }
    }
    setProgress(null);
    setFailures([...refused, ...failed]);
    if (failed.length < files.length) notice.show(`사진 ${files.length - failed.length}장을 올렸습니다`);
    await reread();
  };

  return (
    <section aria-labelledby="images-heading" className="mb-8">
      <h3 id="images-heading" className="mb-2 text-lg font-semibold">사진</h3>
      <ul aria-label="상품 사진" className="grid grid-cols-2 gap-2 sm:grid-cols-4">
        {images.map((img, i) => (
          <li key={img.id} className="space-y-1">
            <img src={`/api/admin/shop/images/${img.id}/thumb`} alt={`${product.name} 사진 ${i + 1}`} className="aspect-square w-full object-cover" />
            {i === 0 && <p className="text-sm font-medium">대표</p>}
            {manage && <DeleteImage id={img.id ?? ""} n={i + 1} deleted={reread} />}
          </li>
        ))}
      </ul>
      {manage && (
        <div
          className="mt-4 space-y-1"
          // 가득 찼거나 올리는 중이어도 기본 동작은 막는다 — 막지 않으면 브라우저가 놓은 파일을 열어 화면을 떠난다
          onDragOver={(e) => e.preventDefault()}
          onDrop={(e) => {
            e.preventDefault();
            if (full || progress !== null) return;
            const files = [...e.dataTransfer.files];
            const ok = files.filter((f) => IMAGE_TYPES.includes(f.type) && f.size <= MAX_BYTES);
            void upload(ok, files.filter((f) => !ok.includes(f)).map((f) => `${f.name}: ${IMAGE_TYPES.includes(f.type) ? TOO_BIG : NOT_IMAGE}`));
          }}
        >
          <Label htmlFor="product-images">사진 올리기 (jpg·png, 한 장 10MB, 상품마다 10장)</Label>
          <input
            id="product-images"
            type="file"
            accept="image/jpeg,image/png"
            multiple
            disabled={full || progress !== null}
            aria-describedby={full ? "product-images-full" : undefined}
            className="block w-full text-sm"
            onChange={(e) => {
              const files = [...(e.target.files ?? [])];
              e.target.value = "";
              if (files.length) void upload(files);
            }}
          />
          {full && <p id="product-images-full" className="text-sm">{FULL}</p>}
        </div>
      )}
      <p role="status" className="text-sm">{progress ?? ""}</p>
      {failures.length > 0 && (
        <div role="alert" className="my-2 rounded-md border border-destructive p-3 text-sm text-destructive">
          <p>올리지 못한 사진이 있습니다</p>
          <ul className="list-disc pl-5">
            {failures.map((f, i) => <li key={i} className="[overflow-wrap:anywhere]">{f}</li>)}
          </ul>
        </div>
      )}
    </section>
  );
}

function DeleteImage({ id, n, deleted }: { id: string; n: number; deleted: () => void }) {
  const save = useSave({
    send: () => api.POST("/api/admin/shop/images/{id}/delete", { params: { path: { id } } }),
    success: "사진을 지웠습니다",
    onSuccess: deleted,
  });
  return <ConfirmButton label={`사진 ${n} 지우기`} title="사진을 지울까요?" destructive save={save} values={null} />;
}
