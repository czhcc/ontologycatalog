-- Optional second business database for the local demo. Run after init.sql.
CREATE DATABASE payroll;
\connect payroll
CREATE SCHEMA hr;
CREATE TABLE hr.bands(code text PRIMARY KEY, title text NOT NULL);
CREATE TABLE hr.people(person_id text PRIMARY KEY, grade text REFERENCES hr.bands(code), allowance numeric(10,2));
CREATE TABLE hr.members(person_id text, project_id text);
INSERT INTO hr.bands VALUES ('G1','初级'),('G2','高级');
INSERT INTO hr.people VALUES ('P1','G2',900),('P2','G1',600),('P5','G1',450);
INSERT INTO hr.members VALUES ('P1','J1'),('P1','J1'),('P2','J2');
COMMENT ON TABLE hr.people IS '薪酬档案，通过人员编号与人事主数据关联。';
COMMENT ON COLUMN hr.people.grade IS '薪级编码，对应薪级字典。';
COMMENT ON COLUMN hr.people.allowance IS '每月岗位津贴，单位为元。';
GRANT USAGE ON SCHEMA hr TO oc_reader;
GRANT SELECT ON ALL TABLES IN SCHEMA hr TO oc_reader;
