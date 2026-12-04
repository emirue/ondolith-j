-- Phase 1-D3: 테마 올리기(1-D 스펙 4절). theme.upload 는 어떤 내장 역할에도 주지 않는다 — admin(superuser)만 갖는다(원문 D15 「빈 열」).
INSERT INTO permissions (key, description) VALUES ('theme.upload', '테마를 올리고 지운다');

-- 내장 테마(default·dark)는 코드 상수라 표에 행이 없다. DB 를 직접 고쳐 넣어도 목록에 같은 키가 둘 생기지 않게 막는다(1-D1 M-2).
-- NOT VALID: 새 행·고친 행만 검사한다. 이미 직접 넣은 행이 있는 설치에서 마이그레이션이 멈추지 않게 기존 행은 보지 않는다
-- ponytail: 내장 키 목록이 Themes.BUILTIN_KEYS 와 겹쳐 있다 — 내장이 늘면 이 CHECK 도 새 마이그레이션으로 고친다
ALTER TABLE themes ADD CONSTRAINT themes_not_builtin CHECK (key NOT IN ('default', 'dark')) NOT VALID;
