import { zodResolver } from "@hookform/resolvers/zod";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { useState } from "react";
import { useForm, type FieldPath } from "react-hook-form";
import { Link, useNavigate, useParams } from "react-router";
import { z } from "zod";
import { useMe } from "@/features/auth/useMe";
import { api } from "@/shared/api/client";
import { LoadError, LoadFailure } from "@/shared/api/load";
import type { components } from "@/shared/api/schema";
import { SaveAlert, useSave } from "@/shared/api/useSave";
import { nameSchema } from "@/shared/lib/siteName";
import { useFocusOnMount } from "@/shared/lib/useFocusOnMount";
import { Button } from "@/shared/ui/button";
import { ConfirmButton } from "@/shared/ui/confirm";
import { Input } from "@/shared/ui/input";
import { Label } from "@/shared/ui/label";
import { tree, VIEW_HINT, type Node } from "./CategoriesPage";
import { ProductImages } from "./ProductImages";
import { ProductOptions } from "./ProductOptions";
import { ProductVariants } from "./ProductVariants";

type ProductDetail = components["schemas"]["ProductDetail"];
type Category = components["schemas"]["CategoryItem"];

/** 서버 Money.MAX_AMOUNT 와 같은 값 */
export const MAX_AMOUNT = 2_000_000_000;
const KO = new Intl.NumberFormat("ko-KR");

/**
 * 정수 칸(해석 12 — Ruling 후보 2). 쉼표와 앞뒤 공백을 떼고 부호 있는 십진 정수만 받는다 — 서버는 숫자만 받는다(화면만의 편의).
 * 출력은 뗀 글자다. 지수·소수는 「정수로 입력하세요」, 범위 밖은 서버 Money.priceError 와 같은 꼴(%,d)이다.
 */
export function wholeText(min: number, max: number) {
  return z
    .string()
    .overwrite((v) => v.replace(/,/g, "").trim())
    .superRefine((v, ctx) => {
      const message = v === "" ? "필수입니다" : !/^[+-]?\d+$/.test(v) ? "정수로 입력하세요" : Number(v) < min || Number(v) > max ? `${KO.format(min)} 이상 ${KO.format(max)} 이하` : null;
      if (message) ctx.addIssue({ code: "custom", message });
    });
}

// 칸 이름은 API 키 그대로다 — 서버 422 의 errors 키가 그 칸 옆에 보인다. 주소는 서버가 페이지 주소 규칙으로 본다
const productSchema = z.object({
  name: nameSchema(200),
  slug: z.string(),
  description: z.string().max(20000, "20,000자 이하"),
  base_price: wholeText(0, MAX_AMOUNT),
  is_visible: z.boolean(),
  category_ids: z.array(z.string()),
});
type Values = z.infer<typeof productSchema>;

const valuesOf = (p?: ProductDetail): Values => ({
  name: p?.name ?? "",
  slug: p?.slug ?? "",
  description: p?.description ?? "",
  base_price: p ? String(p.base_price ?? 0) : "",
  is_visible: p?.is_visible ?? false,
  category_ids: p?.category_ids ?? [],
});

/** /admin/shop/products/new 와 /admin/shop/products/:id(A-502). 두 라우트가 같은 부품이라 id 마다 새로 마운트한다 — 만든 뒤 옮겨도 만들 때의 폼이 남지 않게. */
export function ProductEditPage() {
  const { id } = useParams();
  return <ProductEdit key={id ?? "new"} id={id} />;
}

/**
 * 새 상품은 기본 정보만 그린다 — 사진·옵션은 상품 id 에 붙는다. 카테고리는 새 상품이면 카테고리 GET, 편집이면 상세의 categories 다(A2-12).
 * product.manage 가 없으면 입력이 꺼지고 저장·지우기 단추가 없다(R-11) — 막는 것은 서버다.
 */
function ProductEdit({ id }: { id?: string }) {
  const heading = useFocusOnMount<HTMLHeadingElement>();
  const can = useMe().data?.can;
  // product.view 없는 역할이 만든 뒤 폼을 비운다(key 로 새로 마운트)
  const [fresh, setFresh] = useState(0);
  const detail = useQuery({
    queryKey: ["admin", "shop", "product", id],
    enabled: id !== undefined,
    // 떠나면 지운다 — 로그아웃 뒤 같은 탭의 다른 계정에게 앞 사람의 값이 응답 전에 보이지 않게
    gcTime: 0,
    // 다시 읽기는 내 저장 뒤에만 — 창 초점으로 다시 읽어 고치던 칸이 바뀌지 않게
    refetchOnWindowFocus: false,
    refetchOnReconnect: false,
    queryFn: async () => {
      const { data, response } = await api.GET("/api/admin/shop/products/{id}", { params: { path: { id: id ?? "" } } });
      if (!response.ok || !data) throw new LoadError(response.status);
      return data;
    },
  });
  const categories = useQuery({
    queryKey: ["admin", "shop", "categories"],
    enabled: id === undefined,
    gcTime: 0,
    queryFn: async () => {
      const { data, response } = await api.GET("/api/admin/shop/categories");
      if (!response.ok || !data) throw new LoadError(response.status);
      return data;
    },
  });
  const product = detail.data;
  const items = id === undefined ? categories.data?.items : product?.categories;
  const head = <h2 ref={heading} tabIndex={-1} className="mb-4 text-xl font-semibold outline-none">{id === undefined ? "새 상품" : "상품 편집"}</h2>;
  if (!items) {
    const failed = id === undefined ? categories : detail;
    return (
      <>
        {head}
        {failed.isError && <LoadFailure error={failed.error} failed={id === undefined ? "카테고리를 불러오지 못했습니다" : "상품을 불러오지 못했습니다"} />}
      </>
    );
  }
  const manage = can?.["product.manage"] === true;
  const view = can?.["product.view"] === true;
  return (
    <>
      {head}
      {id === undefined && !view && <p className="mb-4 text-sm">{VIEW_HINT}</p>}
      {id !== undefined && (
        <p className="mb-4 flex flex-wrap gap-4">
          <Link to={`/admin/shop/products/${id}/labels`} className="underline">QR 라벨</Link>
          <Link to={`/admin/shop/stock?product=${id}`} className="underline">이 상품의 재고</Link>
        </p>
      )}
      <section aria-labelledby="basic-heading" className="mb-8">
        <h3 id="basic-heading" className="mb-2 text-lg font-semibold">기본 정보</h3>
        <BasicForm key={fresh} id={id} product={product} categories={items} manage={manage} view={view} cleared={() => setFresh((n) => n + 1)} />
      </section>
      {/* 칸 넷은 각각 다른 폼이다(A2-13). 사진·옵션은 상품 id 에 붙어 편집에서만 */}
      {product && (
        <>
          <ProductImages product={product} />
          <ProductOptions product={product} />
          <ProductVariants product={product} />
        </>
      )}
      {/* 확인 단추는 폼 밖 — 대화상자의 submit 이 React 트리를 따라 폼까지 올라가지 않게 */}
      {id !== undefined && manage && <DeleteButton id={id} />}
    </>
  );
}

/** 기본 정보 폼. 기본값은 마운트 때의 상세다 — 다른 칸의 저장이 상세를 다시 읽어도 고치던 칸을 덮지 않는다. */
function BasicForm({ id, product, categories, manage, view, cleared }: { id?: string; product?: ProductDetail; categories: Category[]; manage: boolean; view: boolean; cleared: () => void }) {
  const navigate = useNavigate();
  const queries = useQueryClient();
  const form = useForm<Values>({ resolver: zodResolver(productSchema), defaultValues: valuesOf(product) });
  const selected = form.watch("category_ids");
  const save = useSave<Values, components["schemas"]["Created"]>({
    send: (v) => {
      const body = { name: v.name, slug: v.slug, description: v.description, base_price: Number(v.base_price), category_ids: v.category_ids };
      // 만들기 본문에는 is_visible 이 없다 — 새 상품은 늘 숨김이다(R-8)
      return id === undefined
        ? api.POST("/api/admin/shop/products", { body })
        : api.POST("/api/admin/shop/products/{id}", { params: { path: { id } }, body: { ...body, is_visible: v.is_visible } });
    },
    success: id === undefined ? "상품을 만들었습니다" : "상품을 저장했습니다",
    // product.view 가 없으면 편집 화면이 403 이다 — 옮기지 않고 이 화면에 알림을 둔다(5.3)
    noticePath: id === undefined && view ? (d) => `/admin/shop/products/${d?.id}` : undefined,
    onSuccess: (d) => {
      queries.invalidateQueries({ queryKey: ["admin", "shop", "products"] });
      if (id !== undefined) queries.invalidateQueries({ queryKey: ["admin", "shop", "product", id] });
      else if (view) navigate(`/admin/shop/products/${d?.id}`);
      else cleared();
    },
    focus: (field) => form.setFocus(field as FieldPath<Values>),
  });
  const toggle = (category: string, on: boolean) =>
    form.setValue("category_ids", on ? [...selected, category] : selected.filter((c) => c !== category), { shouldDirty: true });
  const errors = form.formState.errors;
  const error = (name: keyof Values) => errors[name]?.message ?? save.fieldErrors[name];
  const described = (name: keyof Values) =>
    error(name) ? { "aria-invalid": true as const, "aria-describedby": `${name}-error` } : {};
  const message = (name: keyof Values) => error(name) && <p id={`${name}-error`} className="text-sm text-destructive">{error(name)}</p>;
  const box = "w-full rounded-lg border border-input bg-transparent px-2.5 text-base md:text-sm";
  return (
    <form onSubmit={form.handleSubmit(save.save)} noValidate className="max-w-2xl space-y-4">
      <SaveAlert failure={save.failure} />
      <fieldset disabled={!manage} className="space-y-4">
        <div className="space-y-1">
          <Label htmlFor="name">이름</Label>
          <Input id="name" autoComplete="off" {...described("name")} {...form.register("name")} />
          {message("name")}
        </div>
        <div className="space-y-1">
          <Label htmlFor="slug">주소</Label>
          <Input id="slug" autoComplete="off" {...described("slug")} {...form.register("slug")} />
          {message("slug")}
        </div>
        <div className="space-y-1">
          <Label htmlFor="description">설명</Label>
          <textarea id="description" rows={4} className={`py-1 ${box}`} {...described("description")} {...form.register("description")} />
          {message("description")}
        </div>
        <div className="space-y-1">
          <Label htmlFor="base_price">기본가</Label>
          <Input id="base_price" inputMode="numeric" autoComplete="off" {...described("base_price")} {...form.register("base_price")} />
          {message("base_price")}
        </div>
        {id !== undefined && (
          <div>
            <div className="flex items-center gap-2">
              <input id="is_visible" type="checkbox" aria-describedby="is_visible-hint" {...form.register("is_visible")} />
              <Label htmlFor="is_visible">공개</Label>
            </div>
            <p id="is_visible-hint" className="text-sm">판매 중인 조합이 있어야 공개 화면에서 살 수 있습니다</p>
          </div>
        )}
        <fieldset {...(error("category_ids") ? { "aria-describedby": "category_ids-error" } : {})}>
          <legend className="text-sm font-medium">카테고리</legend>
          <Checks nodes={tree(categories).roots} selected={selected} toggle={toggle} />
          {message("category_ids")}
        </fieldset>
      </fieldset>
      {manage && (
        <Button type="submit" aria-disabled={save.pending || undefined} className="aria-disabled:opacity-50">
          {save.pending ? "처리 중…" : id === undefined ? "만들기" : "저장"}
        </Button>
      )}
    </form>
  );
}

/** 카테고리 체크박스를 트리 순서로 들여 그린다. 이름은 글자로만 그린다. */
function Checks({ nodes, selected, toggle, nested = false }: { nodes: Node[]; selected: string[]; toggle: (id: string, on: boolean) => void; nested?: boolean }) {
  return (
    <ul className={nested ? "ml-6" : undefined}>
      {nodes.map(({ item, kids }) => (
        <li key={item.id}>
          <label className="flex items-center gap-2 py-1 text-sm [overflow-wrap:anywhere]">
            <input type="checkbox" checked={selected.includes(item.id ?? "")} onChange={(e) => toggle(item.id ?? "", e.target.checked)} />
            {item.name}
          </label>
          {kids.length > 0 && <Checks nodes={kids} selected={selected} toggle={toggle} nested />}
        </li>
      ))}
    </ul>
  );
}

function DeleteButton({ id }: { id: string }) {
  const navigate = useNavigate();
  const queries = useQueryClient();
  const save = useSave({
    send: () => api.POST("/api/admin/shop/products/{id}/delete", { params: { path: { id } } }),
    success: "상품을 지웠습니다",
    noticePath: () => "/admin/shop/products",
    onSuccess: () => {
      queries.invalidateQueries({ queryKey: ["admin", "shop", "products"] });
      navigate("/admin/shop/products");
    },
  });
  return <ConfirmButton label="상품 지우기" title="상품을 지울까요?" description="상품과 옵션·조합·재고·사진이 함께 지워집니다" destructive save={save} values={null} />;
}
