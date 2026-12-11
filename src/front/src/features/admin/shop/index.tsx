import { CategoriesPage } from "./CategoriesPage";
import { ProductEditPage } from "./ProductEditPage";
import { ProductsPage } from "./ProductsPage";

/** 관리자 커머스 화면 표. 이 모듈이 커머스 chunk 하나다(3-A1 스펙 5.3, CQ12) — 이후 단계는 이 표와 ADMIN_SCREENS 에 행을 더한다. */
const SCREENS = { categories: CategoriesPage, products: ProductsPage, productNew: ProductEditPage, product: ProductEditPage };

export default function ShopScreen({ screen }: { screen: keyof typeof SCREENS }) {
  const Screen = SCREENS[screen];
  return <Screen />;
}
