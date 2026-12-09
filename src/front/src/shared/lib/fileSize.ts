/** 파일 크기 글자(2-E2 해석 19). 1024 미만은 B, 1 MiB 미만은 KB, 그 위는 MB — 소수 한 자리. */
export function formatSize(bytes: number): string {
  if (bytes < 1024) return `${bytes} B`;
  if (bytes < 1048576) return `${(bytes / 1024).toFixed(1)} KB`;
  return `${(bytes / 1048576).toFixed(1)} MB`;
}
