import { CartPage } from "./CartPage";
import { CheckoutPage } from "./CheckoutPage";
import { GuestLookup } from "./GuestLookup";
import { OrderDetail } from "./OrderDetail";
import { OrderList } from "./OrderList";
import { PaymentFail, PaymentResult } from "./PaymentResult";
import { ProductDetail } from "./ProductDetail";
import { ProductList } from "./ProductList";
import { Receipt } from "./Receipt";
import { ShopBar } from "./ShopBar";
import { TermsView } from "./TermsView";

/** 공개 쇼핑몰 화면 표. 이 모듈이 storefront chunk 하나다(3-B B-15, CQ12) — cms 방문자는 받지 않는다. 관리자 shop chunk 와 다르다. */
const SCREENS = {
  list: ProductList, category: ProductList, product: ProductDetail, cart: CartPage, checkout: CheckoutPage, terms: TermsView,
  paySuccess: PaymentResult, payFail: PaymentFail, orders: OrderList, order: OrderDetail, receipt: Receipt, guest: GuestLookup,
};

export type ShopScreen = keyof typeof SCREENS;

export default function Storefront({ screen }: { screen: ShopScreen }) {
  const Screen = SCREENS[screen];
  return (
    <>
      <ShopBar />
      <Screen />
    </>
  );
}
