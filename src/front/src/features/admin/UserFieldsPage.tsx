import { FieldDefsPage } from "./FieldDefsPage";

/** /admin/user-fields(A-406, Phase 2 스펙 8.5). 본문은 게시판 필드(A-306)와 함께 쓴다 — 「목록에 보임」 칸이 없다(S-20). */
export function UserFieldsPage() {
  return <FieldDefsPage kind="user" />;
}
