import { z } from "zod";

/**
 * 이메일 칸 하나의 규칙(1-E 스펙 6.12): JS trim(NBSP·U+3000·BOM 포함) → 형식 → 254자. 출력은 뺀 값이다.
 * z.email 이 서버 EmailCheck 가 거르는 값(제어 문자·출력 가능한 ASCII 밖)도 거른다. 로그인 칸은 쓰지 않는다.
 */
export const emailSchema = z.string().trim().pipe(z.email("이메일 형식이 아닙니다").max(254, "254자 이하"));
