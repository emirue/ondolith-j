import { lazy, Suspense } from "react";
import { useSite } from "@/features/home/useSite";
import type { ShopScreen } from "@/features/storefront";
import { LoadFailed } from "@/shared/ui/LoadFailed";
import { NotFound } from "@/shared/ui/NotFound";

// 공개 쇼핑몰 화면은 따로 받는다 — cms 방문자는 쇼핑몰 코드를 받지 않는다(3-B B-15, CQ12). 위 import 는 형만이다. 실패하면 같은 대체 화면
const Storefront = lazy(() => import("@/features/storefront").catch(() => ({ default: () => <LoadFailed name="쇼핑몰" /> })));

/** 쇼핑몰 주소의 문(3-B 5.1): 사이트를 읽는 동안은 비우고, shop 이 아니면(읽기 실패 포함) 찾을 수 없음이다. 화면 분기는 편의이고 막는 것은 서버다. */
export function ShopRoute({ screen }: { screen: ShopScreen }) {
  const site = useSite();
  if (site.isPending) return null;
  if (site.data?.type !== "shop") return <NotFound />;
  return <Suspense fallback={null}><Storefront screen={screen} /></Suspense>;
}
