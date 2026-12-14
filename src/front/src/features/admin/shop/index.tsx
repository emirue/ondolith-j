import { CategoriesPage } from "./CategoriesPage";
import { DashboardOrders } from "./DashboardOrders";
import { LabelsPage } from "./LabelsPage";
import { OrderPage } from "./OrderPage";
import { OrdersPage } from "./OrdersPage";
import { PaymentPage } from "./PaymentPage";
import { PaymentsPage } from "./PaymentsPage";
import { PickPage } from "./PickPage";
import { PolicyPage } from "./PolicyPage";
import { ProductEditPage } from "./ProductEditPage";
import { ProductsPage } from "./ProductsPage";
import { StockPage } from "./StockPage";
import { TermsPage } from "./TermsPage";
import { WebhooksPage } from "./WebhooksPage";

/** 관리자 커머스 화면 표. 이 모듈이 커머스 chunk 하나다(3-A1 스펙 5.3, CQ12) — 이후 단계는 이 표와 ADMIN_SCREENS 에 행을 더한다. */
const SCREENS = { categories: CategoriesPage, products: ProductsPage, productNew: ProductEditPage, product: ProductEditPage, terms: TermsPage, policy: PolicyPage, payment: PaymentPage, payments: PaymentsPage, webhooks: WebhooksPage, orders: OrdersPage, order: OrderPage, stock: StockPage, labels: LabelsPage, pick: PickPage, dashboardOrders: DashboardOrders };

export default function ShopScreen({ screen }: { screen: keyof typeof SCREENS }) {
  const Screen = SCREENS[screen];
  return <Screen />;
}
