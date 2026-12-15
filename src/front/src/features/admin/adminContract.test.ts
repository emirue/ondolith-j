import { readdirSync, readFileSync } from "node:fs";
import path from "node:path";
import ts from "typescript";
import { describe, expect, it } from "vitest";

/**
 * 관리 화면 계약 시험(6-A, FR-724·725). 화면마다 쓰지 않고 소스(src/features/admin/**)를 한 번에 거른다.
 * - FR-724: useSave 는 success 문구가 필수이고 성공하면 알림을 낸다(useSave.test). 그래서 「관리 변경 요청은 모두 useSave 의 인자 안에서 나간다」로 본다.
 * - FR-725: 아래 표가 관리 POST 경로를 모두 나눈다(새 경로는 나눌 때까지 Red). 묻는 경로를 보내는 useSave 는 ask·destructive 가 붙은 ConfirmButton 에만 묶이고 save() 를 직접 부르지 않는다.
 *   save 를 다른 컴포넌트의 prop 으로 넘기면 같은 파일의 컴포넌트만 한 단계 따라가고, 못 따라가면 위반이다.
 * 정규식이 아니라 구문 나무로 본다 — 줄바꿈·간접 호출(FieldDefsPage 의 kindOf)에 흔들리지 않게. 한 단계 간접(객체 속성 함수를 useSave 안에서 부름)까지 따라간다.
 * ponytail: 한계 — 경로가 글자 그대로가 아니면 멈추고(throw), save 를 함수 인자·객체로 넘기는 꼴은 보지 않는다. 그런 꼴이 생기면 uses() 를 넓힌다.
 */

const ADMIN = path.resolve(import.meta.dirname);
const SCHEMA = path.resolve(import.meta.dirname, "../../shared/api/schema.d.ts");
const MUTATIONS = new Set(["POST", "PUT", "PATCH", "DELETE"]);

/** FR-725 의 대상(원문 10-requirements FR-725 의 낱말). */
const ASK: Record<string, string> = {
  "/api/admin/attachments/{id}/delete": "삭제",
  "/api/admin/boards/{id}/delete": "삭제",
  "/api/admin/boards/{id}/fields/{fieldId}/delete": "삭제",
  "/api/admin/comments/delete": "삭제",
  "/api/admin/menus/{id}/delete": "삭제",
  "/api/admin/pages/{id}/delete": "삭제",
  "/api/admin/posts/action": "삭제(동작 값 delete)",
  "/api/admin/roles/{id}/permissions/revoke": "권한 빼기",
  "/api/admin/shop/categories/{id}/delete": "삭제",
  "/api/admin/shop/images/{id}/delete": "삭제",
  "/api/admin/shop/orders/{orderNo}/cancel": "취소",
  "/api/admin/shop/orders/{orderNo}/exchanges/{returnId}/complete": "교환 완료",
  "/api/admin/shop/orders/{orderNo}/exchanges/{returnId}/reject": "반품 거부(교환)",
  "/api/admin/shop/orders/{orderNo}/refunds": "환불 접수",
  "/api/admin/shop/orders/{orderNo}/refunds/{refundId}/execute": "환불 실행",
  "/api/admin/shop/orders/{orderNo}/refunds/{refundId}/reject": "환불 거부",
  "/api/admin/shop/orders/{orderNo}/returns/{returnId}/reject": "반품 거부",
  "/api/admin/shop/orders/{orderNo}/returns/{returnId}/settle": "반품 환불 확정",
  "/api/admin/shop/orders/{orderNo}/shipment": "주문 상태 변경(발송 처리 — 배송준비 → 배송중)",
  "/api/admin/shop/orders/{orderNo}/transition": "주문 상태 변경",
  "/api/admin/shop/payments/{paymentId}/resolve": "결제 결과 반영",
  "/api/admin/shop/products/{id}/delete": "삭제",
  "/api/admin/themes/{key}/delete": "삭제",
  "/api/admin/user-fields/{id}/delete": "삭제",
  "/api/admin/users/{id}/deactivate": "계정 비활성화",
  "/api/admin/users/{id}/delete": "삭제",
  "/api/admin/users/{id}/reset-password": "비밀번호 재설정 강제",
  "/api/admin/users/{id}/roles/revoke": "역할 빼기",
};

/** 묻지 않아도 되는 관리 POST. 묻는 것은 막지 않는다(유형 바꾸기·옵션 저장 등은 묻는다). */
const PLAIN = new Set([
  "/api/admin/boards",
  "/api/admin/boards/{id}",
  "/api/admin/boards/{id}/fields",
  "/api/admin/boards/{id}/fields/{fieldId}",
  "/api/admin/comments/{id}",
  "/api/admin/mail",
  "/api/admin/mail/test",
  "/api/admin/menus",
  "/api/admin/menus/{id}",
  "/api/admin/pages",
  "/api/admin/pages/media",
  "/api/admin/pages/{id}",
  "/api/admin/pages/{id}/publish",
  "/api/admin/pages/{id}/unpublish",
  "/api/admin/reauth",
  "/api/admin/roles/{id}/permissions",
  "/api/admin/settings",
  "/api/admin/shop/categories",
  "/api/admin/shop/categories/{id}",
  "/api/admin/shop/orders/{orderNo}/exchanges/{returnId}/collect",
  // 직접 받음·직접 돌려줌은 확인란(「PG 밖에서 … 확인했습니다」)이 묻는 몫이고, 결제사에서 확인함은 기록을 닫는다 — FR-725 목록 밖(3-G R-T7-4)
  "/api/admin/shop/orders/{orderNo}/exchanges/{returnId}/paid-directly",
  "/api/admin/shop/orders/{orderNo}/exchanges/{returnId}/payment/recheck",
  "/api/admin/shop/orders/{orderNo}/exchanges/{returnId}/waive-difference",
  "/api/admin/shop/orders/{orderNo}/pick",
  "/api/admin/shop/orders/{orderNo}/refunds/{refundId}/recheck",
  "/api/admin/shop/orders/{orderNo}/refunds/{refundId}/resolve",
  "/api/admin/shop/orders/{orderNo}/returns/{returnId}/collect",
  "/api/admin/shop/payment",
  "/api/admin/shop/payment/verify",
  "/api/admin/shop/policy",
  "/api/admin/shop/products",
  "/api/admin/shop/products/{id}",
  "/api/admin/shop/products/{id}/images",
  "/api/admin/shop/products/{id}/options",
  "/api/admin/shop/products/{id}/variants",
  "/api/admin/shop/stock/count",
  "/api/admin/shop/stock/receive",
  "/api/admin/shop/terms",
  "/api/admin/site-type",
  "/api/admin/themes",
  "/api/admin/themes/active",
  "/api/admin/user-fields",
  "/api/admin/user-fields/{id}",
  "/api/admin/users",
  "/api/admin/users/{id}/activate",
  "/api/admin/users/{id}/display-name",
  "/api/admin/users/{id}/roles",
]);

/** useSave 밖에서 나가는 변경 요청(파일 경로). 사유와 함께 정확히 이것뿐이어야 한다. */
const OUTSIDE_SAVE: Record<string, string> = {
  "PageEditPage.tsx /api/admin/pages/media": "편집기 안 사진 넣기 — 결과는 본문에 들어간 사진이다. 문서는 아직 저장 전이라 「저장」 알림이 맞지 않는다",
  "MailPage.tsx /api/admin/mail/test": "시험 발송은 상태를 바꾸지 않고 실패도 200 이다 — 결과를 구역의 status 에 그린다(MailPage.test)",
  "shop/PaymentPage.tsx /api/admin/shop/payment/verify": "결제 키 연결 확인은 상태를 바꾸지 않고 실패도 200 이다 — 결과를 구역의 status 에 그린다(PaymentPage.test)",
  "shop/ProductImages.tsx /api/admin/shop/products/{id}/images": "여러 장을 차례로 올린다 — 올린 장 수를 직접 알린다(ProductImages.test 「올린_장_수를_알린다」)",
};

/** 묻는 경로를 보내는 useSave 가 묻지 않는 단추에도 묶인 곳. 단추가 동작 값으로 갈린다. */
const SHARED_SAVE: Record<string, string> = {
  "UserDetailPage.tsx /api/admin/users/{id}/deactivate": "한 useSave 가 활성 상태로 비활성화(destructive)와 활성화(묻지 않음)를 보낸다",
  "PostsModPage.tsx /api/admin/posts/action": "Act 의 useSave 하나가 동작 값을 싣는다 — 삭제만 ask 로 묻고 숨기기·고정·옮기기는 묻지 않는다",
  "shop/OrderPage.tsx /api/admin/shop/orders/{orderNo}/shipment": "ShipmentForm 의 단추 하나가 ask={first} — 발송 처리(배송준비 → 배송중)만 묻고 송장 고치기·교환 송장 넣기는 상태를 옮기지 않아 묻지 않는다",
};

const files = (dir: string): string[] =>
  readdirSync(dir, { withFileTypes: true }).flatMap((e) =>
    e.isDirectory() ? files(path.join(dir, e.name)) : /\.tsx?$/.test(e.name) && !/\.test\.tsx?$/.test(e.name) ? [path.join(dir, e.name)] : [],
  );

const parse = (file: string) => ts.createSourceFile(file, readFileSync(file, "utf8"), ts.ScriptTarget.Latest, true, file.endsWith(".tsx") ? ts.ScriptKind.TSX : ts.ScriptKind.TS);

function walk(node: ts.Node, visit: (n: ts.Node) => void) {
  visit(node);
  node.forEachChild((c) => walk(c, visit));
}

const isCallTo = (n: ts.Node, name: string): n is ts.CallExpression => ts.isCallExpression(n) && ts.isIdentifier(n.expression) && n.expression.text === name;

/** schema.d.ts 의 paths 가운데 post 가 있는 /api/admin/ 경로. */
function adminPosts(): string[] {
  const sf = parse(SCHEMA);
  const out: string[] = [];
  walk(sf, (n) => {
    if (!ts.isInterfaceDeclaration(n) || n.name.text !== "paths") return;
    for (const m of n.members) {
      if (!ts.isPropertySignature(m) || !m.name || !ts.isStringLiteral(m.name) || !m.name.text.startsWith("/api/admin/")) continue;
      const post = m.type && ts.isTypeLiteralNode(m.type) ? m.type.members.find((p) => p.name && ts.isIdentifier(p.name) && p.name.text === "post") : undefined;
      if (post && ts.isPropertySignature(post) && post.type && post.type.kind !== ts.SyntaxKind.NeverKeyword) out.push(m.name.text);
    }
  });
  return out;
}

type Call = { file: string; path: string; saves: ts.CallExpression[]; sf: ts.SourceFile };

/** 관리 소스의 api.POST·PUT·PATCH·DELETE 와 그것을 감싼 useSave(한 단계 간접 포함). */
function calls(): Call[] {
  const out: Call[] = [];
  for (const file of files(ADMIN)) {
    const sf = parse(file);
    const saves: ts.CallExpression[] = [];
    walk(sf, (n) => isCallTo(n, "useSave") && saves.push(n));
    walk(sf, (n) => {
      if (!ts.isCallExpression(n) || !ts.isPropertyAccessExpression(n.expression)) return;
      const { expression: target, name } = n.expression;
      if (!ts.isIdentifier(target) || target.text !== "api" || !MUTATIONS.has(name.text)) return;
      const first = n.arguments[0];
      const rel = path.relative(ADMIN, file);
      if (!first || !ts.isStringLiteral(first)) throw new Error(`${rel}: 경로가 글자 그대로가 아니다`);
      let enclosing: ts.CallExpression[] = [];
      let property: string | undefined;
      for (let p: ts.Node | undefined = n.parent; p; p = p.parent) {
        if (isCallTo(p, "useSave")) {
          enclosing = [p];
          break;
        }
        if (!property && ts.isPropertyAssignment(p) && ts.isIdentifier(p.name)) property = p.name.text;
      }
      // 한 단계 간접: 객체 속성 함수(kindOf 의 remove 등)를 useSave 의 인자 안에서 부른다
      if (!enclosing.length && property) {
        enclosing = saves.filter((s) => {
          let hit = false;
          walk(s, (c) => {
            if (ts.isCallExpression(c) && ts.isPropertyAccessExpression(c.expression) && c.expression.name.text === property) hit = true;
          });
          return hit;
        });
      }
      out.push({ file: rel, path: first.text, saves: enclosing, sf });
    });
  }
  return out;
}

/** 같은 파일의 컴포넌트 tag 가 prop 을 풀어 받은 이름과 그 함수. 없으면 undefined. */
function child(sf: ts.SourceFile, tag: string, prop: string): { scope: ts.Node; name: string } | undefined {
  let fn: ts.SignatureDeclaration | undefined;
  walk(sf, (n) => {
    if (ts.isFunctionDeclaration(n) && n.name?.text === tag) fn = n;
    if (ts.isVariableDeclaration(n) && ts.isIdentifier(n.name) && n.name.text === tag && n.initializer && ts.isFunctionLike(n.initializer)) fn = n.initializer;
  });
  const param = fn?.parameters[0]?.name;
  if (!fn || !param || !ts.isObjectBindingPattern(param)) return undefined;
  const el = param.elements.find((e) => (e.propertyName ?? e.name).getText(sf) === prop);
  return el && ts.isIdentifier(el.name) ? { scope: fn, name: el.name.text } : undefined;
}

type Use = { direct: boolean; buttons: ts.JsxAttributes[]; lost: string[] };

/**
 * scope 안에서 name(useSave 의 결과)을 쓰는 곳: 직접 부른 .save(), <ConfirmButton save={name}>, 그 밖의 JSX 속성으로 넘긴 곳.
 * 넘긴 곳은 같은 파일의 컴포넌트면 한 단계 따라간다(OrderPage 의 ShipmentForm). 못 따라가면 lost — 묻는지 볼 수 없어 위반이다.
 */
function uses(sf: ts.SourceFile, scope: ts.Node, name: string, depth: number): Use {
  const out: Use = { direct: false, buttons: [], lost: [] };
  walk(scope, (n) => {
    if (ts.isCallExpression(n) && ts.isPropertyAccessExpression(n.expression) && n.expression.name.text === "save" && n.expression.expression.getText(sf) === name) out.direct = true;
    if (!ts.isJsxAttribute(n) || !n.initializer || !ts.isJsxExpression(n.initializer) || n.initializer.expression?.getText(sf) !== name) return;
    const tag = n.parent.parent.tagName.getText(sf);
    const prop = n.name.getText(sf);
    if (tag === "ConfirmButton" && prop === "save") return void out.buttons.push(n.parent);
    const next = depth > 0 ? child(sf, tag, prop) : undefined;
    if (!next) return void out.lost.push(`<${tag} ${prop}>`);
    const inner = uses(sf, next.scope, next.name, depth - 1);
    out.direct ||= inner.direct;
    out.buttons.push(...inner.buttons);
    out.lost.push(...inner.lost);
  });
  return out;
}

const attr = (attrs: ts.JsxAttributes, name: string) => attrs.properties.find((p): p is ts.JsxAttribute => ts.isJsxAttribute(p) && p.name.getText() === name);

/** 속성이 켜져 있다(값 없이 쓰거나 {true}). */
function on(attrs: ts.JsxAttributes, name: string): boolean {
  const a = attr(attrs, name);
  if (!a) return false;
  return !a.initializer || (ts.isJsxExpression(a.initializer) && a.initializer.expression?.kind === ts.SyntaxKind.TrueKeyword);
}

/** 속성이 있고 {false} 가 아니다 — ask={first} 처럼 값에 따라 묻는다. */
function maybe(attrs: ts.JsxAttributes, name: string): boolean {
  const a = attr(attrs, name);
  return !!a && !(a.initializer && ts.isJsxExpression(a.initializer) && a.initializer.expression?.kind === ts.SyntaxKind.FalseKeyword);
}

/** SHARED_SAVE 만 넘어가는 문제의 표시 — 묻는 단추는 있고, 묻지 않는 단추도 있다. */
const MIXED = "묻지 않는 단추도 있다";

/** 묻는 경로를 보내는 useSave 하나의 문제(없으면 null). 그 useSave 를 둔 컴포넌트(가장 가까운 함수) 안만 본다 — 한 파일에 `const save` 가 여럿이다. */
function askProblem(sf: ts.SourceFile, save: ts.CallExpression): string | null {
  const decl = save.parent;
  if (!ts.isVariableDeclaration(decl) || !ts.isIdentifier(decl.name)) return "useSave 를 변수에 담지 않았다";
  const name = decl.name.text;
  let scope: ts.Node = decl;
  while (!ts.isSourceFile(scope) && !ts.isFunctionLike(scope)) scope = scope.parent;
  const { direct, buttons, lost } = uses(sf, scope, name, 1);
  if (direct) return `${name}.save() 를 직접 부른다(확인 창을 건너뛴다)`;
  if (lost.length) return `${name} 을 ${lost.join(", ")} 로 넘긴다(같은 파일의 컴포넌트가 아니라 묻는지 볼 수 없다)`;
  if (!buttons.length) return `${name} 을 쓰는 ConfirmButton 이 없다`;
  if (buttons.some((b) => on(b, "submit"))) return `${name} 의 ConfirmButton 이 submit 꼴이다(폼 제출이 묻지 않고 보낸다)`;
  if (!buttons.some((b) => maybe(b, "ask") || maybe(b, "destructive"))) return `${name} 의 ConfirmButton 이 하나도 묻지 않는다(ask·destructive 없음)`;
  if (buttons.some((b) => !on(b, "ask") && !on(b, "destructive"))) return `${name} 에 ${MIXED}(값으로 갈린다)`;
  return null;
}

describe("관리 화면 계약(FR-724·725)", () => {
  const all = calls();

  it("관리_POST_경로는_모두_묻는다_묻지_않는다로_나뉘고_표에_낡은_경로가_없다", () => {
    const posts = adminPosts();
    expect(posts.length).toBeGreaterThan(50);
    expect(posts.filter((p) => !(p in ASK) && !PLAIN.has(p)), "표에 없는 경로").toEqual([]);
    expect([...Object.keys(ASK), ...PLAIN].filter((p) => !posts.includes(p)), "schema 에 없는 경로").toEqual([]);
    expect(Object.keys(ASK).filter((p) => PLAIN.has(p))).toEqual([]);
  });

  it("FR-724_관리_변경_요청은_useSave_안에서_나간다(성공하면_알림)", () => {
    expect(all.length).toBeGreaterThan(50);
    const outside = [...new Set(all.filter((c) => !c.saves.length).map((c) => `${c.file} ${c.path}`))];
    expect(outside.sort()).toEqual(Object.keys(OUTSIDE_SAVE).sort());
  });

  it("FR-725_묻는_경로를_보내는_useSave_는_묻는_ConfirmButton_에만_묶인다", () => {
    const problems: string[] = [];
    const shared: string[] = [];
    for (const c of all.filter((c) => c.path in ASK)) {
      for (const save of c.saves) {
        const problem = askProblem(c.sf, save);
        if (!problem) continue;
        const key = `${c.file} ${c.path}`;
        if (key in SHARED_SAVE && problem.includes(MIXED)) shared.push(key);
        else problems.push(`${key}: ${problem} — FR-725 「${ASK[c.path]}」`);
      }
    }
    expect(problems).toEqual([]);
    expect([...new Set(shared)].sort()).toEqual(Object.keys(SHARED_SAVE).sort());
  });

  it("묻는_경로는_관리_화면에서_모두_쓰인다(표만_있고_화면이_없으면_시험이_헛돈다)", () => {
    const used = new Set(all.map((c) => c.path));
    expect(Object.keys(ASK).filter((p) => !used.has(p))).toEqual([]);
  });
});
