import { useQuery } from "@tanstack/react-query";
import { Link, useNavigate } from "react-router";
import { api } from "@/shared/api/client";
import { LoadError } from "@/shared/api/load";
import type { components } from "@/shared/api/schema";
import { Button } from "@/shared/ui/button";
import { Input } from "@/shared/ui/input";

type Category = components["schemas"]["CategoryItem"];

// 키는 모두 ["shop", …] 아래다 — 장바구니는 요청자마다 달라 로그인·로그아웃이 통째로 지운다(3-B 5.1)

/** 내 장바구니(GET /api/shop/cart). 띠의 줄 수와 장바구니 화면이 같은 쿼리를 쓴다. */
export function useCart() {
  return useQuery({
    queryKey: ["shop", "cart"],
    queryFn: async ({ signal }) => {
      const { data, response } = await api.GET("/api/shop/cart", { signal });
      if (!response.ok || !data) throw new LoadError(response.status);
      return data;
    },
  });
}

/** 카테고리를 깊이마다 중첩 목록의 링크로 그린다. 이름은 글자로만. 순환은 서버가 막는다(3-A1). */
function Branch({ items, parent }: { items: Category[]; parent: string | null }) {
  // ponytail: 마디마다 전체를 거른다(O(n²)) — 카테고리가 수천이 되면 부모별 Map 하나로
  const kids = items.filter((c) => (c.parent_id ?? null) === parent);
  if (kids.length === 0) return null;
  return (
    <ul className={parent ? "ml-4" : "flex flex-wrap gap-x-4 gap-y-1"}>
      {kids.map((c) => (
        <li key={c.id} className="min-w-0">
          <Link to={`/shop/c/${c.slug}`} className="underline [overflow-wrap:anywhere]">{c.name}</Link>
          <Branch items={items} parent={c.id ?? null} />
        </li>
      ))}
    </ul>
  );
}

/** 쇼핑몰 화면 위의 띠(3-B 5.1): 카테고리 트리, 상품 검색(/shop?q= — 쪽은 1), 「장바구니 (n)」, 「주문 조회」(3-F PF-26). 공개 머리글(index 묶음)은 바꾸지 않는다. */
export function ShopBar() {
  const navigate = useNavigate();
  const categories = useQuery({
    queryKey: ["shop", "categories"],
    queryFn: async ({ signal }) => {
      const { data, response } = await api.GET("/api/shop/categories", { signal });
      if (!response.ok || !data) throw new LoadError(response.status);
      return data;
    },
  });
  const count = useCart().data?.items?.length;
  return (
    <nav aria-label="쇼핑몰" className="mx-auto flex max-w-3xl flex-wrap items-start gap-x-6 gap-y-2 px-6 pt-4 text-sm">
      {categories.data && <Branch items={categories.data} parent={null} />}
      <form
        role="search"
        aria-label="상품 검색"
        className="flex min-w-0 items-center gap-2"
        onSubmit={(e) => {
          e.preventDefault();
          navigate(`/shop?${new URLSearchParams({ q: String(new FormData(e.currentTarget).get("q") ?? "") })}`);
        }}
      >
        <Input type="search" name="q" aria-label="상품 검색" placeholder="상품 검색" className="min-w-0" />
        <Button type="submit" variant="outline">검색</Button>
      </form>
      <Link to="/cart" className="underline">{count === undefined ? "장바구니" : `장바구니 (${count})`}</Link>
      <Link to="/orders" className="underline">주문 조회</Link>
    </nav>
  );
}
