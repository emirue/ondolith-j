# 카페형 예제 테마 Implementation Plan

**Goal:** 배포하는 사람이 올려 쓰는 카페형 예제 테마를 주고, 깨지지 않게 시험으로 지킨다.
**Spec:** `docs/superpowers/specs/2026-12-20-cafe-design.md`

### Task 1: 예제 테마와 시험
- [x] `ExampleThemesTest` 작성 → `examples/themes` 가 없어서 실패하는 것 확인(NoSuchFile).
- [x] `examples/themes/cafe.json`·`README.md` 작성 → 시험 통과.
- [ ] `docs/decisions.md` 에 C-1·C-2, `scripts/check-public.sh`, 전체 백엔드 시험, 커밋·PR.
