import { useParams } from "react-router";
import { FieldDefsPage } from "./FieldDefsPage";

/** /admin/boards/:id/fields(A-306, 스펙 4.5). 본문은 회원 항목(A-406)과 함께 쓴다. */
export function BoardFieldsPage() {
  const { id = "" } = useParams();
  return <FieldDefsPage kind="board" boardId={id} />;
}
