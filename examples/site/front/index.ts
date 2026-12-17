/*
 * 사이트 화면의 입구(사이트 확장 스펙 2.7). 코어의 @site 별칭이 이 이름(index.ts)을 가리킨다 — JSX 는 site.tsx 에 둔다.
 * mise run site-example 이 이 폴더를 코어의 src/front/src/extension/site/ 에 복사하고 ONDOLITHJ_SITE=1 로 빌드한다.
 * 코어 부품은 @/extension/api 와 @/extension/types 만 쓴다(약속). 코어의 HTML 싱크 검사(tests/html-sinks.test.sh)도 이 복사본을 본다.
 */
export { SITE } from "./site";
