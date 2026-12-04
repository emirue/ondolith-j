/** 페이지 모양 표(1-D 스펙 6.7). 서버 shared/PageTemplates 의 허용 목록과 같다. 표 밖 값은 default 로 그린다. */
export const PAGE_TEMPLATES = {
  default: { label: "기본", main: "mx-auto max-w-2xl p-6" },
  wide: { label: "넓게", main: "mx-auto max-w-5xl p-6" },
  centered: { label: "가운데", main: "mx-auto max-w-2xl p-6 text-center" },
} as const;

export type PageTemplate = keyof typeof PAGE_TEMPLATES;

export const PAGE_TEMPLATE_KEYS = Object.keys(PAGE_TEMPLATES) as [PageTemplate, ...PageTemplate[]];

export const templateOf = (value: string | null | undefined): PageTemplate =>
  value !== undefined && value !== null && Object.hasOwn(PAGE_TEMPLATES, value) ? (value as PageTemplate) : "default";
