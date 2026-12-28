-- Initializer for a new local demo cluster only.
CREATE ROLE oc_meta LOGIN PASSWORD 'demo-meta';
CREATE ROLE oc_reader LOGIN PASSWORD 'demo-read';
CREATE DATABASE ontology_catalog OWNER oc_meta;
CREATE DATABASE business;
\connect business
CREATE SCHEMA hr;
CREATE TABLE hr.people(person_id text PRIMARY KEY, full_name text NOT NULL, dept_id text);
CREATE TABLE hr.contact(user_id text PRIMARY KEY, email text);
CREATE TABLE hr.departments(code text PRIMARY KEY, title text NOT NULL);
CREATE TABLE hr.projects(code text PRIMARY KEY, title text NOT NULL);
CREATE TABLE hr.members(person_id text, project_id text);
CREATE TABLE hr.employment(id text PRIMARY KEY, person_id text, dept_id text, job text, since date);
INSERT INTO hr.people VALUES ('P1','张三','D1'),('P2','李四','D2'),('P3','王五','D1');
INSERT INTO hr.contact VALUES ('P1','zhang@example.org'),('P2','li@example.org'),('P4','new@example.org');
INSERT INTO hr.departments VALUES ('D1','研发部'),('D2','产品部');
INSERT INTO hr.projects VALUES ('J1','知识图谱'),('J2','业务推演');
INSERT INTO hr.members VALUES ('P1','J1'),('P1','J2'),('P2','J2');
INSERT INTO hr.employment VALUES ('E1','P1','D1','工程师','2020-01-01'),
 ('E2','P1','D1','技术经理','2024-01-01'),('E3','P2','D2','产品经理','2023-01-01');
GRANT USAGE ON SCHEMA hr TO oc_reader;
GRANT SELECT ON ALL TABLES IN SCHEMA hr TO oc_reader;
ALTER ROLE oc_reader SET default_transaction_read_only=on;
COMMENT ON TABLE hr.employment IS '人员的每次任职独立记录，同一人员可以多次进入同一部门。';
COMMENT ON COLUMN hr.employment.since IS '本次任职的开始日期，不代表首次入职日期。';
COMMENT ON TABLE hr.people IS '人员主数据，以人员编号唯一标识。';
COMMENT ON COLUMN hr.people.full_name IS '人事系统登记的姓名。';
