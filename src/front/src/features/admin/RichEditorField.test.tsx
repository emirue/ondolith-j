import type { Editor } from "@tiptap/react";
import { useEditor } from "@tiptap/react";
import { render } from "@testing-library/react";
import { MemoryRouter } from "react-router";
import { describe, expect, it, vi } from "vitest";
import { RichEditorField } from "./RichEditor";

// useEditor 는 만든 편집기를 1ms 안에 올리지 못하면 부수고 새로 만든다. 첫 그림의 편집기가 효과 전에 이미 부서져 있을 수 있다(1-D3 Task 16 E2E 에서 본 꼴)
vi.mock("@tiptap/react", async (importOriginal) => ({
  ...(await importOriginal<typeof import("@tiptap/react")>()),
  useEditor: vi.fn(),
  useEditorState: () => null,
}));

describe("RichEditorField", () => {
  it("부서진_편집기는_부모에게_알리지_않고_살아_있는_것만_알린다", () => {
    const dead = { isDestroyed: true, setOptions: () => {} } as unknown as Editor;
    const live = { isDestroyed: false, setOptions: () => {} } as unknown as Editor;
    const onEditor = vi.fn();
    const field = () => <MemoryRouter><RichEditorField onChange={() => {}} onEditor={onEditor} label="본문" labelId="l" /></MemoryRouter>;
    vi.mocked(useEditor).mockReturnValue(dead);
    const { rerender } = render(field());
    expect(onEditor).not.toHaveBeenCalledWith(dead);
    vi.mocked(useEditor).mockReturnValue(live);
    rerender(field());
    expect(onEditor).toHaveBeenLastCalledWith(live);
  });

  it("언마운트되면_부모에게_null_을_알린다", () => {
    const live = { isDestroyed: false, setOptions: () => {} } as unknown as Editor;
    const onEditor = vi.fn();
    vi.mocked(useEditor).mockReturnValue(live);
    const { unmount } = render(<MemoryRouter><RichEditorField onChange={() => {}} onEditor={onEditor} label="본문" labelId="l" /></MemoryRouter>);
    expect(onEditor).toHaveBeenLastCalledWith(live);
    unmount();
    expect(onEditor).toHaveBeenLastCalledWith(null);
  });
});
