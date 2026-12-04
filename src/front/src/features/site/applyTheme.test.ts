import { afterEach, beforeEach, describe, expect, it } from "vitest";
import { themeVectors } from "@/test-vectors";
import { applyTheme, COLOR_VARS } from "./applyTheme";

type Theme = NonNullable<Parameters<typeof applyTheme>[1]>;

const COLORS = {
  background: "#fbfdff", foreground: "#0b1b2b", muted: "#e6eef7", "muted-foreground": "#3a4d63",
  primary: "#0b5cad", "primary-foreground": "#ffffff", border: "#b8c7d9",
};
const theme = (t: Partial<Theme> = {}): Theme => ({
  key: "ocean", base: "light", colors: null, font: "sans", density: "normal", radius: "medium",
  layout: { header: "bar", menu: "inline" }, ...t,
});
const ALL_VARS = Object.values(COLOR_VARS).flat();
// 만진 흔적: style 속성에 남은 사용자 정의 속성, data-*, dark 클래스
const traces = (el: HTMLElement) => ({
  style: el.hasAttribute("style"),
  data: Object.keys(el.dataset),
  dark: el.classList.contains("dark"),
});

let root: HTMLElement;
beforeEach(() => { root = document.createElement("div"); });
afterEach(() => { document.documentElement.removeAttribute("style"); });

describe("applyTheme", () => {
  it("hex_허용_벡터는_모든_파생_변수에_들어간다", () => {
    for (const v of themeVectors.hex.allow) {
      for (const [key, vars] of Object.entries(COLOR_VARS)) {
        applyTheme(root, theme({ colors: { ...COLORS, [key]: v } }));
        for (const name of vars) expect(root.style.getPropertyValue(name), `${key} ${v}`).toBe(v);
      }
    }
  });

  it("hex_거부_벡터는_하나도_들어가지_않는다", () => {
    expect(themeVectors.hex.reject.length).toBeGreaterThan(40);
    for (const v of themeVectors.hex.reject) {
      for (const key of Object.keys(COLOR_VARS)) {
        applyTheme(root, theme({ colors: { ...COLORS, [key]: v } as Theme["colors"] }));
        for (const name of COLOR_VARS[key as keyof typeof COLOR_VARS])
          expect(root.style.getPropertyValue(name), `${key} ${JSON.stringify(v)}`).toBe("");
        // 거부된 칸 하나만 빠지고 나머지 여섯 색은 그대로다
        expect(root.style.getPropertyValue("--primary") !== "" || key === "primary").toBe(true);
      }
    }
  });

  it("거부_값이_이전_값을_남기지_않는다", () => {
    applyTheme(root, theme({ colors: COLORS }));
    applyTheme(root, theme({ colors: { ...COLORS, primary: "url(//evil.example/a)" } }));
    expect(root.style.getPropertyValue("--primary")).toBe("");
    expect(root.style.getPropertyValue("--background")).toBe("#fbfdff");
  });

  it("color_파생이_표대로", () => {
    applyTheme(root, theme({ colors: COLORS }));
    const want: Record<string, string> = {
      "--background": "#fbfdff", "--card": "#fbfdff", "--popover": "#fbfdff",
      "--foreground": "#0b1b2b", "--card-foreground": "#0b1b2b", "--popover-foreground": "#0b1b2b",
      "--secondary-foreground": "#0b1b2b", "--accent-foreground": "#0b1b2b",
      "--muted": "#e6eef7", "--secondary": "#e6eef7", "--accent": "#e6eef7",
      "--muted-foreground": "#3a4d63", "--primary": "#0b5cad", "--primary-foreground": "#ffffff",
      "--border": "#b8c7d9", "--input": "#b8c7d9",
    };
    expect(ALL_VARS.sort()).toEqual(Object.keys(want).sort());
    for (const [name, v] of Object.entries(want)) expect(root.style.getPropertyValue(name), name).toBe(v);
  });

  it("colors_가_null_이면_색을_쓰지_않는다", () => {
    applyTheme(root, theme({ colors: null }));
    expect(root.hasAttribute("style")).toBe(false);
    expect(root.style.length).toBe(0);
  });

  it("base_dark_는_dark_클래스", () => {
    applyTheme(root, theme({ base: "dark" }));
    expect(root).toHaveClass("dark");
    applyTheme(root, theme({ base: "light" }));
    expect(root).not.toHaveClass("dark");
    applyTheme(root, theme({ base: "future" }));
    expect(root).not.toHaveClass("dark");
  });

  it("열거형은_data_속성으로_쓴다", () => {
    applyTheme(root, theme({ font: "serif", density: "compact", radius: "large" }));
    expect(root.dataset).toMatchObject({ font: "serif", density: "compact", radius: "large" });
  });

  it("theme_가_undefined_이면_기본", () => {
    applyTheme(root, undefined);
    expect(traces(root)).toEqual({ style: false, data: [], dark: false });
  });

  it("모르는_열거형은_기본으로_그린다", () => {
    applyTheme(root, theme({ font: "future", density: "huge", radius: "round" }));
    expect(root.dataset).toMatchObject({ font: "sans", density: "normal", radius: "medium" });
    applyTheme(root, theme({ font: undefined, density: "<script>", radius: "" }));
    expect(root.dataset).toMatchObject({ font: "sans", density: "normal", radius: "medium" });
  });

  it("색이_없는_테마는_style_속성이_없고_색이_있으면_사용자_정의_속성뿐이다", () => {
    applyTheme(root, theme());
    expect(root.hasAttribute("style")).toBe(false);
    applyTheme(root, theme({ colors: COLORS }));
    expect(root.style.length).toBe(ALL_VARS.length);
    for (let i = 0; i < root.style.length; i++) expect(root.style.item(i)).toMatch(/^--/);
  });

  it("돌려준_함수가_모든_흔적을_지운다", () => {
    const off = applyTheme(root, theme({ base: "dark", colors: COLORS, font: "mono", density: "relaxed", radius: "none" }));
    expect(traces(root)).toMatchObject({ style: true, dark: true });
    off();
    expect(traces(root)).toEqual({ style: false, data: [], dark: false });
  });

  it("미리보기_상자에도_같은_함수", () => {
    const box = document.createElement("section");
    const off = applyTheme(box, theme({ colors: COLORS, radius: "small" }));
    expect(box.style.getPropertyValue("--primary")).toBe("#0b5cad");
    expect(box.dataset.radius).toBe("small");
    off();
    expect(traces(box)).toEqual({ style: false, data: [], dark: false });
  });

  it("같은_함수를_두_번_부르면_이전_값이_남지_않는다", () => {
    applyTheme(root, theme({ base: "dark", colors: COLORS, font: "mono" }));
    applyTheme(root, theme({ base: "light", colors: null, font: "sans" }));
    expect(traces(root)).toEqual({ style: false, data: ["font", "density", "radius"], dark: false });
    expect(root.dataset.font).toBe("sans");
    applyTheme(root, undefined);
    expect(traces(root)).toEqual({ style: false, data: [], dark: false });
  });
});
