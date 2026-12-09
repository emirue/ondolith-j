import { describe, expect, it } from "vitest";
import { formatSize } from "./fileSize";

describe("formatSize", () => {
  it("크기는_B_KB_MB_로_읽힌다", () => {
    expect([0, 1023, 1024, 1536, 1048576, 20971520].map(formatSize)).toEqual(["0 B", "1023 B", "1.0 KB", "1.5 KB", "1.0 MB", "20.0 MB"]);
  });
});
