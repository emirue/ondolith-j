-- 사이트 표는 site_ 로 시작한다. 코어 뒤에 사이트 기록표(site_flyway_schema_history)로 돈다
CREATE TABLE site_hello (
    id   bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    text text   NOT NULL
);
INSERT INTO site_hello (text) VALUES ('안녕하세요');
