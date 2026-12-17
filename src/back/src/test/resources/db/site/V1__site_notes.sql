-- 시험용 사이트 표(사이트 확장 스펙 4절 PR1). 사이트 Flyway(site_flyway_schema_history)가 코어 뒤에 돌린다.
CREATE TABLE site_notes (
    id   bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    body text   NOT NULL
);

INSERT INTO site_notes (body) VALUES ('첫 메모');
