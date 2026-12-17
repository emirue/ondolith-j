-- site_ 로 시작하지 않는 표를 만든다 — 사이트 마이그레이션 검사가 돌기 전에 거부해야 한다(SiteMigrationsTest)
CREATE TABLE site_fine (id int);
CREATE TABLE notes (id int);
